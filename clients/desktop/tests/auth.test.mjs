import { test } from "node:test";
import assert from "node:assert/strict";
import { Auth, origin, server } from "../build/desktop/src/application/ui/auth.js";
import { Workspace } from "../build/desktop/src/application/ui/workspace.js";
import { session, peer, actor, friend } from "./fixture.mjs";

// Only the IPC boundary is replaced. Auth builds actual Requests, decodes
// Responses and maintains the production per-account credential pointers.
function bridge(t, handler) {
  const saved = new Map();
  const calls = [];
  const invoke = async (cmd, { slot, value, url, body, method, headers }) => {
    if (cmd === "credential_write") {
      saved.set(slot, value);
      return;
    }
    if (cmd === "credential_read") return saved.get(slot) ?? null;
    if (cmd === "credential_remove") {
      saved.delete(slot);
      return;
    }
    assert.equal(cmd, "native_https");
    assert.ok(url.startsWith(server + "/v1/"));
    const req = { url, method, headers, body: body.length ? JSON.parse(Buffer.from(body)) : undefined };
    calls.push(req);
    const [status, data] = await handler(req);
    return [
      status,
      { "content-type": "application/json", "cache-control": "no-store" },
      data ? [...Buffer.from(JSON.stringify(data).replace('"epoch64"', "9007199254740993"))] : [],
    ];
  };
  globalThis.window = { __TAURI_INTERNALS__: { invoke } };
  t.after(() => {
    delete globalThis.window;
  });
  return { saved, calls };
}
function accepted(refresh, userId = actor) {
  return {
    session: {
      sessionId: session.sessionId,
      userId,
      clientType: "DESKTOP",
      status: "ACTIVE",
      sessionEpoch: "epoch64",
    },
    tokens: {
      accessToken: "test-access",
      accessTokenExpiresInSeconds: 900,
      refreshToken: refresh,
      refreshTokenExpiresInSeconds: 1800,
      refreshTokenDelivery: "RESPONSE_BODY_FOR_OS_SECURE_STORAGE",
    },
    replacedExistingSession: false,
  };
}

test("desktop origin cannot be changed to an untrusted or credential-bearing endpoint", () => {
  for (const input of [
    "http://localhost:8443",
    "https://user@localhost:8443",
    "https://localhost:8443/?x=1",
    "https://example.test",
  ])
    assert.throws(() => origin(input));
});
test("login preserves epoch and concurrent refreshes rotate once in the account slot, followed by logout", async (t) => {
  const { saved, calls } = bridge(t, ({ url }) =>
    url.endsWith("/logout") ? [204] : [200, accepted(url.endsWith("/login") ? "first" : "rotated")],
  );
  const auth = new Auth(server);
  assert.equal((await auth.login("amy", "test-only-input")).sessionEpoch, session.sessionEpoch);
  const slot = server + "/" + actor + "/" + session.sessionId;
  assert.equal(saved.get(slot), "first");
  assert.equal(saved.get(server + "/current"), slot);
  const [one, two] = await Promise.all([auth.refresh(), auth.refresh()]);
  assert.equal(one, two);
  assert.equal(saved.get(slot), "rotated");
  assert.equal(calls.length, 2);
  assert.equal(calls[0].body.protocolVersion, "1");
  assert.equal(calls[0].body.clientType, "DESKTOP");
  assert.equal(calls[1].body.refreshToken, "first");
  await auth.logout();
  assert.equal(saved.size, 0);
  assert.equal(auth.session, null);
  assert.equal(calls[2].headers.authorization, "Bearer test-access");
});
test("an unrelated refresh response cannot change the active account", async (t) => {
  const { saved } = bridge(t, ({ url }) =>
    url.endsWith("/login") ? [200, accepted("first")] : [200, accepted("wrong", peer)],
  );
  const auth = new Auth(server);
  await auth.login("amy", "test-only-input");
  await assert.rejects(auth.refresh(), { kind: "invalid_server_response" });
  assert.equal(auth.session.userId, actor);
  assert.equal(saved.get(saved.get(server + "/current")), "first");
});
test("logout wins over a late rotation and prevents credential resurrection", async (t) => {
  const gate = Promise.withResolvers(),
    result = Promise.withResolvers();
  const { saved } = bridge(t, ({ url }) => {
    if (url.endsWith("/login")) return [200, accepted("first")];
    gate.resolve();
    return result.promise;
  });
  const auth = new Auth(server);
  await auth.login("amy", "test-only-input");
  const refresh = auth.refresh();
  await gate.promise;
  await auth.clear();
  result.resolve([200, accepted("late")]);
  await assert.rejects(refresh, { kind: "session_expired" });
  assert.equal(saved.size, 0);
  assert.equal(auth.session, null);
});
test("register requires 201 and login failures never publish an authorized workspace", async (t) => {
  const { saved } = bridge(t, ({ url }) =>
    url.endsWith("/register")
      ? [200, { user: friend.user }]
      : [401, { error: { code: "AUTH_INVALID_CREDENTIALS" } }],
  );
  const ui = new Workspace();
  assert.equal(await ui.register("amy", "test-only-input", "test-only-input"), false);
  assert.equal(ui.snapshot().error, "Invalid server response");
  await ui.login(server, "amy", "test-only-input");
  assert.equal(ui.snapshot().session, null);
  assert.equal(ui.snapshot().busy, false);
  assert.equal(ui.snapshot().error, "Invalid username or password");
  assert.equal(saved.size, 0);
});
test("user search, full friend list and idempotent PUT use the bound session", async (t) => {
  const { calls } = bridge(t, ({ url, method }) => {
    if (url.endsWith("/login")) return [200, accepted("first")];
    if (url.includes("/users/search?")) return [200, { users: [friend.user] }];
    if (method === "PUT")
      return [
        200,
        {
          friendshipId: friend.friendshipId,
          directConversationId: friend.directConversationId,
          created: false,
          normalizedPair: { lowUserId: actor, highUserId: peer },
          memberUserIds: [actor, peer],
        },
      ];
    return [200, { friends: [friend] }];
  });
  const auth = new Auth(server);
  await auth.login("amy", "test-only-input");
  assert.deepEqual(await auth.search("bob"), [friend.user]);
  assert.deepEqual(await auth.friends(), [friend]);
  assert.equal(await auth.add(peer), friend.directConversationId);
  assert.equal(calls.at(-1).url, server + "/v1/friends/" + peer);
  assert.equal(calls.at(-1).body, undefined);
  assert.ok(calls.slice(1).every((r) => r.headers.authorization === "Bearer test-access"));
});
test("retiring a previous account never removes the current account pointer", async (t) => {
  const { saved } = bridge(t, ({ body }) => [
    200,
    accepted("refresh", body.username === "amy" ? actor : peer),
  ]);
  const a = new Auth(server),
    b = new Auth(server);
  await a.login("amy", "test-only-input");
  await b.login("bob", "test-only-input");
  await a.clear();
  assert.equal(await new Auth(server).savedAccount(), peer);
  await b.clear();
  assert.equal(saved.size, 0);
});
