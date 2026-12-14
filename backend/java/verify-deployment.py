"""Exercise an isolated local Compose deployment. Each run creates three test users."""

import argparse
import http.client
import json
import secrets
import ssl
import uuid
from websockets.exceptions import ConnectionClosedOK
from websockets.sync.client import connect


def uid():
    return str(uuid.uuid4())


def run(port, ctx):
    def req(method, path, expected, body=None, token=None):
        h = http.client.HTTPSConnection("localhost", port, timeout=12, context=ctx)
        headers = {"Content-Type": "application/json"} if body is not None else {}
        if token:
            headers["Authorization"] = "Bearer " + token
        try:
            h.request(
                method, path, json.dumps(body).encode() if body is not None else None, headers
            )
            r = h.getresponse()
            data = r.read()
            assert r.status == expected, (method, path.split("?")[0], expected, r.status)
            if path.startswith("/v1/"):
                assert r.getheader("Cache-Control") == "no-store"
            return json.loads(data) if data and path.startswith("/v1/") else {}
        finally:
            h.close()

    def frame(ws, kind, payload):
        rid = uid()
        ws.send(json.dumps(dict(protocolVersion="1.0", type=kind, requestId=rid, payload=payload)))
        reply = json.loads(ws.recv(8))
        assert reply["requestId"] == rid
        return reply

    def wsconnect():
        return connect(
            f"wss://localhost:{port}/v1/ws",
            ssl=ctx,
            origin="http://tauri.localhost",
            proxy=None,
            open_timeout=10,
            close_timeout=4,
        )

    def bind(ws, t):
        ack = frame(ws, "auth.bind", {"accessToken": t["tokens"]["accessToken"]})
        assert ack["type"] == "auth.ack" and ack["payload"]["status"] == "bound"
        assert ack["payload"]["sessionId"] == t["session"]["sessionId"]
        assert frame(ws, "ping", {})["type"] == "pong"

    def revoked(ws, t, expected):
        event = json.loads(ws.recv(10))
        assert event["type"] == "session.revoked" and event["payload"] == dict(
            sessionId=t["session"]["sessionId"], reason=expected
        )
        try:
            ws.recv(5)
        except ConnectionClosedOK:
            return
        raise AssertionError("expected socket closure")

    req("GET", "/__infra/health", 404)
    req("GET", "/v1/users/me", 401)
    print("PASS trusted TLS, private health not exposed, missing token 401")
    with wsconnect() as ws:
        ack = frame(ws, "message.send", {})
        assert ack["type"] == "message.ack" and ack["payload"]["error"]["code"] == "AUTH_REQUIRED"
    with wsconnect() as ws:
        ack = frame(ws, "auth.bind", {"accessToken": "invalid-test-token"})
        assert ack["type"] == "auth.ack" and ack["payload"]["error"]["code"] == "AUTH_TOKEN_INVALID"
    print("PASS WSS unbound request and invalid identity rejected")
    pw = secrets.token_urlsafe(30)
    users = {}
    prefix = "demo" + secrets.token_hex(6)
    for u in ["alice", "bob", "carol"]:
        users[u] = req(
            "POST", "/v1/auth/register", 201, dict(username=prefix + u, password=pw, displayName=u)
        )["user"]["userId"]
    client = dict(
        clientType="DESKTOP", deviceId="desktop", protocolVersion="1", clientVersion="smoke"
    )

    def login():
        return req(
            "POST", "/v1/auth/login", 200, dict(username=prefix + "alice", password=pw, **client)
        )

    first = login()
    rotation = dict(refreshToken=first["tokens"]["refreshToken"], **client)
    current = req("POST", "/v1/auth/refresh/native", 200, rotation)
    assert current["tokens"]["refreshToken"] != rotation["refreshToken"]
    req("POST", "/v1/auth/refresh/native", 401, rotation)
    token = current["tokens"]["accessToken"]
    assert req("GET", "/v1/users/me", 200, token=token)["user"]["userId"] == users["alice"]
    matches = req("GET", "/v1/users/search?username=" + prefix + "bob", 200, token=token)
    assert [u["userId"] for u in matches["users"]] == [users["bob"]]
    print("PASS register, login, me, search, refresh rotation and replay rejection")
    for friend in ("bob", "carol"):
        url = "/v1/friends/" + users[friend]
        a = req("PUT", url, 201, token=token)
        b = req("PUT", url, 200, token=token)
        assert a["directConversationId"] == b["directConversationId"]
    assert len(req("GET", "/v1/friends", 200, token=token)["friends"]) == 2
    create = dict(requestId=uid(), memberUserIds=[users["bob"]])
    group = req("POST", "/v1/groups", 201, create, token)
    assert group == req("POST", "/v1/groups", 201, create, token)
    add = dict(requestId=uid(), memberUserIds=[users["carol"]])
    path = "/v1/groups/" + group["conversationId"] + "/members"
    added = req("POST", path, 200, add, token)
    assert added == req("POST", path, 200, add, token) and added["addedMemberUserIds"] == [
        users["carol"]
    ]
    req("POST", path, 409, dict(requestId=add["requestId"], memberUserIds=[users["bob"]]), token)
    rows = set()
    cursor = ""
    base = "/v1/conversations?requestId=" + uid() + "&limit=2"
    for i in range(4):
        page = req("GET", base + cursor, 200, token=token)
        assert 0 < len(page["items"]) <= 2
        for r in page["items"]:
            row = (r["conversationId"], r["member"]["user"]["userId"])
            assert row not in rows
            rows.add(row)
        if not page["hasMore"]:
            break
        cursor = (
            "&afterConversationId="
            + page["next"]["afterConversationId"]
            + "&afterMemberUserId="
            + page["next"]["afterMemberUserId"]
        )
    assert (
        len(rows) == 7
        and not page["hasMore"]
        and {u for g, u in rows if g == group["conversationId"]} == set(users.values())
    )
    print(
        "PASS friends, group create and add, idempotency, conflict, four pages and seven distinct rows"
    )
    with wsconnect() as ws:
        bind(ws, current)
        new = login()
        revoked(ws, current, "REPLACED")
        req("GET", "/v1/users/me", 401, token=token)
    print("PASS WSS bind, ping/pong, replacement, old connection closed and old token rejected")
    newtoken = new["tokens"]["accessToken"]
    with wsconnect() as ws:
        bind(ws, new)
        req("POST", "/v1/auth/logout", 204, {}, newtoken)
        revoked(ws, new, "LOGOUT")
        req("GET", "/v1/users/me", 401, token=newtoken)
    print("PASS WSS rebind, logout, notification and close")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--ca", required=True, help="Caddy local root certificate for the test deployment"
    )
    parser.add_argument("--port", type=int, default=8443)
    parser.add_argument(
        "--isolated",
        action="store_true",
        required=True,
        help="Confirm localhost is an isolated test project",
    )
    args = parser.parse_args()
    if not __debug__ or not 1024 <= args.port <= 65535:
        parser.error("Use normal Python assertion mode and a port between 1024 and 65535")
    run(args.port, ssl.create_default_context(cafile=args.ca))
