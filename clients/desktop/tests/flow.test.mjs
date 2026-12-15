import assert from "node:assert/strict";
import { test } from "node:test";
import { SendApplication } from "../build/desktop/src/application/send.js";
import { SyncApplication } from "../build/desktop/src/application/sync/application.js";
import { snapshotLoader } from "../build/desktop/src/application/sync/snapshots.js";
import { SyncHttp } from "../build/shared/protocol-sdk/src/sync/http.js";
import { actor, peer, chat, id, session, friend, members, page, ack, message, database } from "./fixture.mjs";

const endpoint = "https://localhost:8443";
const wss = "wss://localhost:8443/v1/ws";
function client(t, repo) {
  const sockets = [];
  const app = new SendApplication(repo, session, (url) => {
    assert.equal(url, wss);
    const socket = {
      sent: [],
      send(raw) {
        this.sent.push(JSON.parse(raw));
      },
      close() {
        this.closed = true;
      },
    };
    sockets.push(socket);
    return socket;
  });
  t.after(() => app.close());
  const receive = async (type, requestId, payload) => {
    const data = JSON.stringify({ protocolVersion: "1.0", type, requestId, payload }).replace(
      '"epoch64"',
      "9007199254740993",
    );
    sockets.at(-1).onmessage({ data });
    await app.idle();
  };
  const connect = async (overrides = {}) => {
    app.connect(wss);
    const socket = sockets.at(-1);
    socket.onopen();
    const bind = socket.sent[0];
    assert.equal(bind.type, "auth.bind");
    assert.deepEqual(bind.payload, { accessToken: session.accessToken });
    await receive("auth.ack", bind.requestId, {
      status: "bound",
      sessionId: session.sessionId,
      userId: actor,
      clientType: "DESKTOP",
      sessionEpoch: "epoch64",
      ...overrides,
    });
    return socket;
  };
  return { app, receive, connect };
}

test("a mismatched account cannot bind or send and a retired connection cannot revoke its replacement", async (t) => {
  const repo = await database(t);
  const { app, connect, receive } = client(t, repo);
  const reasons = [];
  app.onSessionNotice = (reason) => reasons.push(reason);
  const wrong = await connect({ userId: peer });
  assert.equal(app.state.connection, "offline");
  assert.equal(wrong.closed, true);
  await app.send(chat, "offline");
  assert.equal(wrong.sent.length, 1);
  const old = await connect(),
    closed = old.onclose,
    late = old.onmessage;
  await connect();
  assert.equal(app.state.connection, "ready");
  closed({ code: 1008, reason: "AUTH_TOKEN_EXPIRED" });
  late({ data: "{}" });
  assert.equal(app.state.connection, "ready");
  await receive("session.revoked", id(99), { sessionId: id(12), reason: "REPLACED" });
  assert.deepEqual(reasons, []);
  await connect();
  await receive("session.revoked", id(100), { sessionId: session.sessionId, reason: "REPLACED" });
  assert.deepEqual(reasons, ["REPLACED"]);
});

test("lost ACK retains exact text and request ID, and push, ACK and history converge", async (t) => {
  const repo = await database(t);
  const { app, connect, receive } = client(t, repo);
  const a = await connect();
  const rid = await app.send(chat, message.content.text);
  app.disconnect();
  await app.idle();
  assert.equal((await repo.messages(chat))[0][3], "FAILED");
  const b = await connect();
  await app.retry(chat, rid);
  assert.deepEqual(a.sent[1], b.sent[1]);
  assert.equal(b.sent[1].requestId, rid);
  const { status, ...fields } = ack;
  const delivered = { ...fields, senderId: actor, content: message.content };
  await receive("message.ack", rid, { ...ack, conversationId: id(6) });
  assert.equal((await repo.messages(chat))[0][3], "SENDING");
  await receive("message.created", id(90), delivered);
  await receive("message.ack", rid, ack);
  await receive("message.created", id(91), delivered);
  await app.mergeMessages([{ ...delivered, requestId: rid }]);
  const rows = await repo.messages(chat);
  assert.equal(rows.length, 1);
  assert.deepEqual(rows[0].slice(0, 5), [rid, actor, message.content.text, "SENT", ack.messageId]);
  assert.equal(await repo.contiguous(chat), 1n);
});

test("a late committed ACK resolves a timed-out echo once, without another send", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const repo = await database(t);
  const { app, connect, receive } = client(t, repo);
  const socket = await connect();
  await app.openConversation(chat);
  const rid = await app.send(chat, message.content.text);
  const { status, ...fields } = ack;
  const push = { ...fields, senderId: actor, content: message.content };
  await receive("message.created", ack.messageId, push);
  t.mock.timers.tick(15000);
  await app.idle();
  assert.equal(await repo.contiguous(chat), 0n);
  assert.equal(app.state.messages.find((row) => row[0] === rid)[3], "FAILED");
  const deliveries = [];
  app.observeDelivery((c, n) => deliveries.push([c, n]));
  await receive("message.ack", rid, { ...ack, conversationId: id(7) });
  await receive("message.ack", ack.messageId, ack);
  assert.deepEqual(deliveries, []);
  await receive("message.ack", rid, ack);
  await receive("message.ack", rid, ack);
  assert.deepEqual(deliveries, [[chat, 1n]]);
  assert.deepEqual(app.state.messages, [
    [rid, actor, message.content.text, "SENT", ack.messageId, "1", ack.createdAt],
  ]);
  assert.deepEqual(await repo.messages(chat), app.state.messages);
  assert.equal(await repo.contiguous(chat), 1n);
  assert.equal(socket.sent.filter((frame) => frame.type === "message.send").length, 1);
});

test("late ACKs for identical texts follow request IDs and cannot skip a gap", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const repo = await database(t);
  const { app, connect, receive } = client(t, repo);
  await connect();
  const first = await app.send(chat, "same");
  const second = await app.send(chat, "same");
  t.mock.timers.tick(15000);
  await app.idle();
  await receive("message.ack", second, { ...ack, messageId: id(12), seq: 2 });
  assert.equal(await repo.contiguous(chat), 0n);
  assert.deepEqual(
    (await repo.messages(chat)).map((r) => [r[0], r[3]]),
    [
      [second, "SENT"],
      [first, "FAILED"],
    ],
  );
  await receive("message.ack", first, ack);
  assert.equal(await repo.contiguous(chat), 2n);
  assert.deepEqual(
    (await repo.messages(chat)).map((r) => r[0]),
    [first, second],
  );
});

test("reconnect, rejection and unsent local rows do not authorize late confirmation", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const repo = await database(t);
  const { app, connect, receive } = client(t, repo);
  const offline = await app.send(chat, "offline");
  const old = await connect();
  const stale = old.onmessage;
  const prior = await app.send(chat, "prior");
  t.mock.timers.tick(15000);
  await app.idle();
  await connect();
  stale({
    data: JSON.stringify({ protocolVersion: "1.0", type: "message.ack", requestId: prior, payload: ack }),
  });
  const rejected = await app.send(chat, "rejected");
  t.mock.timers.tick(15000);
  await app.idle();
  await receive("message.ack", rejected, {
    status: "rejected",
    error: { code: "MESSAGE_REQUEST_CONFLICT", message: "Conflict" },
  });
  for (const rid of [offline, prior, rejected]) await receive("message.ack", rid, ack);
  assert.deepEqual(
    (await repo.messages(chat)).map((r) => r[3]),
    ["FAILED", "FAILED", "FAILED"],
  );
  assert.equal(await repo.contiguous(chat), 0n);
  assert.equal(app.state.error, "MESSAGE_REQUEST_CONFLICT");
});

test("a retry that fails before writing does not invalidate the original send", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const repo = await database(t);
  const { app, connect, receive } = client(t, repo);
  const socket = await connect();
  const rid = await app.send(chat, "original");
  t.mock.timers.tick(15000);
  await app.idle();
  socket.send = () => {
    throw new DOMException("Write failed", "InvalidStateError");
  };
  await app.retry(chat, rid);
  const unsent = await app.send(chat, "never written");
  await receive("message.ack", unsent, ack);
  await receive("message.ack", rid, ack);
  assert.deepEqual(
    (await repo.messages(chat)).map((row) => [row[0], row[3]]),
    [
      [rid, "SENT"],
      [unsent, "FAILED"],
    ],
  );
  assert.equal(socket.sent.length, 2);
});

test("a rejection without a conversation cannot cancel matching IDs in two chats", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const repo = await database(t);
  const { app, connect, receive } = client(t, repo);
  const other = id(13);
  await connect();
  for (const conversationId of [chat, other]) {
    await repo.localSend({ ...message, conversationId });
    await app.retry(conversationId, message.requestId);
  }
  t.mock.timers.tick(15000);
  await app.idle();
  await receive("message.ack", message.requestId, {
    status: "rejected",
    error: { code: "MESSAGE_REQUEST_CONFLICT", message: "Conflict" },
  });
  await receive("message.ack", message.requestId, ack);
  assert.equal((await repo.messages(chat))[0][3], "SENT");
  assert.equal((await repo.messages(other))[0][3], "FAILED");
  await receive("message.ack", message.requestId, { ...ack, conversationId: other, messageId: id(14) });
  assert.equal((await repo.messages(other))[0][3], "SENT");
});

test("history or a successful retry retires the timed-out request before another ACK arrives", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const repo = await database(t);
  const { app, connect, receive } = client(t, repo);
  const socket = await connect();
  const first = await app.send(chat, message.content.text);
  const second = await app.send(chat, "retry");
  t.mock.timers.tick(15000);
  await app.idle();
  const { status, ...fields } = ack;
  await app.mergeMessages([{ ...message, ...fields, requestId: first }]);
  const deliveries = [];
  app.observeDelivery((c, n) => deliveries.push([c, n]));
  await receive("message.ack", first, ack);
  await app.retry(chat, second);
  assert.deepEqual(socket.sent[2], socket.sent[3]);
  const confirmed = { ...ack, seq: 2, messageId: id(12) };
  await receive("message.ack", second, confirmed);
  await receive("message.ack", second, confirmed);
  assert.deepEqual(deliveries, [[chat, 2n]]);
  assert.equal(await repo.contiguous(chat), 2n);
  assert.equal((await repo.messages(chat)).length, 2);
});

test("rejected request is a visible failure, a different account cannot retry it", async (t) => {
  const repo = await database(t);
  const { app, connect, receive } = client(t, repo);
  await connect();
  const rid = await app.send(chat, "test");
  await receive("message.ack", rid, {
    status: "rejected",
    error: { code: "MESSAGE_REQUEST_CONFLICT", message: "Conflict" },
  });
  assert.equal((await repo.messages(chat))[0][3], "FAILED");
  assert.equal(app.state.error, "MESSAGE_REQUEST_CONFLICT");
  const other = await database(t);
  const accountB = new SendApplication(other, { ...session, userId: peer });
  await assert.rejects(accountB.retry(chat, rid), /Invalid protocol/);
  assert.deepEqual(await other.messages(chat), []);
  accountB.close();
});

function response(value, status = 200) {
  return new Response(JSON.stringify(value), {
    status,
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}
async function syncing(t, fetcher) {
  const repo = await database(t);
  const { app } = client(t, repo);
  const sync = new SyncApplication(
    app,
    new SyncHttp(endpoint, session, fetcher),
    snapshotLoader(endpoint, session, fetcher, () => false, repo),
  );
  t.after(() => sync.close());
  return { sync, repo };
}
test("incomplete friend snapshot cannot advance a cursor, retry and split conversation page are atomic", async (t) => {
  let complete = false;
  const calls = [];
  const { sync, repo } = await syncing(t, async (input, init) => {
    const url = new URL(input);
    assert.equal(init.headers.Authorization, "Bearer " + session.accessToken);
    calls.push(url.pathname);
    const request = init.body && JSON.parse(init.body);
    switch (url.pathname) {
      case "/v1/sync/user":
        return response({
          ...(request.cursor === "0" ? page() : page("conversation.changed", 2)),
          hasMore: request.cursor === "0",
          requestId: request.requestId,
        });
      case "/v1/friends":
        return response({ friends: complete ? [friend] : [] });
      case "/v1/conversations": {
        const second = url.searchParams.has("afterMemberUserId");
        if (second) assert.equal(url.searchParams.get("afterMemberUserId"), actor);
        return response({
          requestId: url.searchParams.get("requestId"),
          items: [members[second ? 1 : 0]],
          hasMore: !second,
          next: { afterConversationId: second ? "" : chat, afterMemberUserId: second ? "" : actor },
        });
      }
      case "/v1/sync/conversation":
        return response({
          syncVersion: "1.0",
          requestId: request.requestId,
          type: "sync.conversation.page",
          conversationId: chat,
          messages: [],
          hasMore: false,
        });
      default:
        assert.fail(url.pathname);
    }
  });
  await assert.rejects(sync.synchronize(), { kind: "protocol" });
  assert.equal(await repo.cursor(), "0");
  assert.deepEqual(await repo.friends(), []);
  assert.deepEqual(calls, ["/v1/sync/user", "/v1/friends"]);
  complete = true;
  await sync.synchronize();
  assert.equal(await repo.cursor(), "opaque2");
  assert.deepEqual(await repo.friends(), [friend]);
  assert.deepEqual(await repo.members(), members);
  assert.equal(sync.state.status, "idle");
});

test("failed history page with a sequence gap never advances conversation progress", async (t) => {
  const { sync, repo } = await syncing(t, async (input, init) => {
    const { requestId } = JSON.parse(init.body);
    if (input.endsWith("/user")) return response({ ...page(), events: [], nextCursor: "0", requestId });
    return response({
      syncVersion: "1.0",
      requestId,
      type: "sync.conversation.page",
      conversationId: chat,
      messages: [{ ...message, messageId: ack.messageId, createdAt: ack.createdAt, seq: 2 }],
      hasMore: false,
    });
  });
  await assert.rejects(sync.openConversation(chat), { kind: "protocol" });
  assert.equal(await repo.contiguous(chat), 0n);
  assert.deepEqual(await repo.messages(chat), []);
});

test("an expired token is distinguished from revoked credentials", async (t) => {
  const { sync, repo } = await syncing(t, async (input, init) =>
    response(
      {
        requestId: JSON.parse(init.body).requestId,
        error: { code: "AUTH_TOKEN_EXPIRED", message: "Expired" },
      },
      401,
    ),
  );
  await assert.rejects(sync.synchronize(), { kind: "authentication" });
  assert.equal(sync.state.error, "access_expired");
  assert.equal(await repo.cursor(), "0");
});

test("only a rejected in-flight ACK can signal expired access", async (t) => {
  const repo = await database(t);
  const { app, connect, receive } = client(t, repo);
  const notices = [];
  app.onSessionNotice = (code) => notices.push(code);
  await connect();
  const rid = await app.send(chat, "  ");
  const rejection = { status: "rejected", error: { code: "AUTH_TOKEN_EXPIRED", message: "Expired" } };
  await receive("message.ack", id(30), rejection);
  assert.deepEqual(notices, []);
  await receive("message.ack", rid, rejection);
  await app.idle();
  assert.deepEqual(notices, ["AUTH_TOKEN_EXPIRED"]);
  assert.equal((await repo.messages(chat))[0][3], "FAILED");
});

test("membership event requires its target and a current snapshot before advancing", async (t) => {
  let mode = "missing-id";
  const { sync, repo } = await syncing(t, async (input, init) => {
    const url = new URL(input);
    const request = init.body && JSON.parse(init.body);
    if (url.pathname === "/v1/sync/user") {
      const current = page("membership.changed");
      if (mode !== "missing-id") current.events[0].userId = peer;
      return response({ ...current, requestId: request.requestId });
    }
    if (url.pathname === "/v1/conversations") {
      if (mode === "race") await repo.replaceMembers(actor, members);
      return response({
        requestId: url.searchParams.get("requestId"),
        items: mode === "missing-target" ? [] : members,
        hasMore: false,
        next: { afterConversationId: "", afterMemberUserId: "" },
      });
    }
    assert.equal(url.pathname, "/v1/sync/conversation");
    return response({
      syncVersion: "1.0",
      type: "sync.conversation.page",
      requestId: request.requestId,
      conversationId: chat,
      messages: [],
      hasMore: false,
    });
  });
  for (mode of ["missing-id", "missing-target"]) {
    await assert.rejects(sync.synchronize(), { kind: "protocol" });
    assert.equal(await repo.cursor(), "0");
    assert.deepEqual(await repo.members(), []);
  }
  mode = "race";
  await assert.rejects(sync.synchronize());
  assert.equal(sync.state.error, "storage");
  assert.equal(await repo.cursor(), "0");
  assert.equal(await repo.membersVersion(), "0");
  mode = "ok";
  await sync.synchronize();
  assert.equal(await repo.cursor(), "opaque1");
  assert.equal(await repo.membersVersion(), "1");
  assert.deepEqual(await repo.members(), members);
});

test("a friend GET superseded by manual refresh rolls back its entire sync page", async (t) => {
  const { sync, repo } = await syncing(t, async (input, init) => {
    const path = new URL(input).pathname;
    if (path === "/v1/sync/user") return response({ ...page(), requestId: JSON.parse(init.body).requestId });
    assert.equal(path, "/v1/friends");
    await repo.replaceFriends(actor, [friend], "-1");
    return response({ friends: [{ ...friend, user: { ...friend.user, displayName: "Outdated" } }] });
  });
  await assert.rejects(sync.synchronize());
  assert.equal(sync.state.error, "storage");
  assert.equal(await repo.cursor(), "0");
  assert.deepEqual(await repo.friends(), [friend]);
  assert.equal(await repo.friendsVersion(), "0");
});
