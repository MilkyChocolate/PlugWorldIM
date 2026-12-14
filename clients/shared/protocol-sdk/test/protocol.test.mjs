import { test } from "node:test";
import assert from "node:assert/strict";
import { content, decode, envelope, WireFailure } from "../dist/send/wire.js";
import {
  userRequest,
  conversationRequest,
  conversationPage,
  userPage,
  SyncFailure,
} from "../dist/sync/wire.js";
import { SyncHttp } from "../dist/sync/http.js";

const requestId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const conversationId = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
const messageId = "cccccccc-cccc-4ccc-8ccc-cccccccccccc";
const userId = "dddddddd-dddd-4ddd-8ddd-dddddddddddd";
const createdAt = "2026-12-14T12:00:00Z";
const body = { kind: "TEXT", text: " \n🌱 " };
const ack = { status: "committed", conversationId, messageId, seq: 1, createdAt };
const frame = (type, payload) => JSON.stringify({ protocolVersion: "1.0", type, requestId, payload });
const event = {
  eventId: messageId,
  kind: "friend.changed",
  subjectId: conversationId,
  revision: 1,
  cursor: "opaque+x/=",
};
const page = {
  syncVersion: "1.0",
  type: "sync.user.page",
  requestId,
  events: [event],
  nextCursor: event.cursor,
  hasMore: true,
};
const message = { conversationId, seq: 1, messageId, senderId: userId, requestId, createdAt, content: body };
const history = {
  syncVersion: "1.0",
  type: "sync.conversation.page",
  requestId,
  conversationId,
  messages: [message],
  hasMore: false,
};
const session = { userId, sessionId: messageId, sessionEpoch: 1n, accessToken: "test" };
const endpoint = "https://localhost:8443",
  signal = new AbortController().signal;
const headers = { "Content-Type": "application/json", "Cache-Control": "no-store" };

test("outbound frames keep whitespace and count Unicode code points, never add sender identity", () => {
  const payload = { conversationId, content: body };
  assert.deepEqual(JSON.parse(envelope("message.send", requestId, payload)), {
    protocolVersion: "1.0",
    type: "message.send",
    requestId,
    payload,
  });
  assert.equal(content({ kind: "TEXT", text: "🌱".repeat(4096) }).text.length, 8192);
  for (const text of ["", "🌱".repeat(4097)])
    assert.throws(() => content({ kind: "TEXT", text }), WireFailure);
  assert.throws(() => envelope("message.send", requestId, { ...payload, senderId: userId }), WireFailure);
  assert.throws(() => envelope("auth.bind", requestId, { accessToken: "test", userId }), WireFailure);
});

test("ACK, realtime, session epoch, revision and history seq round trip exact signed 64-bit integers", () => {
  for (const n of [9007199254740993n, 9223372036854775807n]) {
    const exact = (raw) => raw.replace(/"(seq|sessionEpoch|revision)":1/, '"$1":' + n);
    assert.equal(decode(exact(frame("message.ack", ack))).payload.seq, n);
    const { requestId: _, ...created } = message;
    assert.equal(decode(exact(frame("message.created", created))).payload.seq, n);
    const bound = { status: "bound", userId, sessionId: messageId, clientType: "DESKTOP", sessionEpoch: 1 };
    assert.equal(decode(exact(frame("auth.ack", bound))).payload.sessionEpoch, n);
    assert.equal(userPage(exact(JSON.stringify(page)), requestId, "0").events[0].revision, n);
    assert.equal(
      conversationPage(exact(JSON.stringify(history)), requestId, conversationId, n - 1n).messages[0].seq,
      n,
    );
    assert.ok(conversationRequest(requestId, conversationId, n).includes('"afterSeq":' + n + "}"));
  }
  assert.throws(
    () => conversationRequest(requestId, conversationId, Number.MAX_SAFE_INTEGER + 1),
    SyncFailure,
  );
});

test("invalid ACK status, duplicate keys, malformed integer tokens, impossible dates and unknown errors fail closed", () => {
  const good = frame("message.ack", ack);
  for (const raw of [
    good + "[]",
    good.replace('"seq":1', '"seq":1,"\\u0073eq":2'),
    ...["0", "-1", "1e99999", "1.0", "1e0", '"1"', "9223372036854775808"].map((n) =>
      good.replace('"seq":1', '"seq":' + n),
    ),
    frame("message.ack", { ...ack, status: "pending" }),
    good.replace("12-14", "02-30"),
    frame("message.ack", { status: "rejected", error: { code: "UNKNOWN", message: "failed" } }),
  ])
    assert.throws(() => decode(raw), WireFailure);
  for (const code of ["MESSAGE_REQUEST_CONFLICT", "AUTHORIZATION_DENIED"]) {
    assert.equal(
      decode(frame("message.ack", { status: "rejected", error: { code, message: "rejected" } })).payload.error
        .code,
      code,
    );
  }
});

test("message rejection keeps the Gateway authentication code and the original request ID", () => {
  for (const code of [
    "AUTH_REQUIRED",
    "AUTH_TOKEN_INVALID",
    "AUTH_TOKEN_EXPIRED",
    "AUTH_SESSION_REVOKED",
    "AUTH_SESSION_EPOCH_STALE",
    "AUTH_CLIENT_TYPE_MISMATCH",
  ]) {
    const rejected = decode(
      frame("message.ack", { status: "rejected", error: { code, message: "Rejected" } }),
    );
    assert.equal(rejected.requestId, requestId);
    assert.equal(rejected.payload.status, "rejected");
    assert.equal(rejected.payload.error.code, code);
  }
});

test("user cursor stays opaque, empty page keeps cursor, unknown and incomplete events fail", () => {
  assert.equal(JSON.parse(userRequest(requestId, event.cursor)).cursor, event.cursor);
  const empty = { ...page, events: [], hasMore: false };
  assert.deepEqual(userPage(JSON.stringify(empty), requestId, event.cursor), empty);
  for (const changes of [
    { requestId: messageId },
    { events: [] },
    { nextCursor: "other" },
    { events: [event, event] },
    { events: [{ ...event, kind: "membership.changed" }] },
    { events: [{ ...event, kind: "unsupported" }] },
    { events: [{ ...event, cursor: "0" }], nextCursor: "0" },
    { events: Array(101).fill(event) },
  ])
    assert.throws(() => userPage(JSON.stringify({ ...page, ...changes }), requestId, "0"), SyncFailure);
  assert.throws(() => userPage(JSON.stringify(page), requestId, event.cursor), SyncFailure);
});

test("only membership.changed carries a sibling affected userId and its revision stays exact", () => {
  const membership = { ...event, kind: "membership.changed", userId };
  const raw = JSON.stringify({ ...page, events: [membership] }).replace(
    '"revision":1',
    '"revision":9223372036854775807',
  );
  assert.deepEqual(userPage(raw, requestId, "0").events, [{ ...membership, revision: 9223372036854775807n }]);
  for (const invalid of [
    { ...membership, userId: "bad" },
    { ...membership, userId: undefined },
    { ...membership, userId: undefined, payload: { userId } },
    { ...event, userId },
    { ...event, kind: "conversation.changed", userId },
  ])
    assert.throws(
      () => userPage(JSON.stringify({ ...page, events: [invalid] }), requestId, "0"),
      SyncFailure,
    );
});

test("conversation page checks membership of every row, strict continuity, request correlation and terminal empty page", () => {
  const pageFor = (changes) =>
    conversationPage(JSON.stringify({ ...history, ...changes }), requestId, conversationId, 0n);
  assert.deepEqual(pageFor({ messages: [] }), { messages: [], hasMore: false });
  for (const changes of [
    { requestId: messageId },
    { conversationId: messageId },
    { messages: [{ ...message, conversationId: messageId }] },
    { messages: [{ ...message, seq: 2 }] },
    { messages: [message, { ...message, seq: 2 }] },
    { messages: [], hasMore: true },
    { messages: Array(101).fill(message) },
  ])
    assert.throws(() => pageFor(changes), SyncFailure);
});

test("HTTPS sync sends Bearer only in headers and retains authentication codes", async () => {
  const http = new SyncHttp(
    endpoint,
    session,
    async (url, init) => {
      assert.equal(url, endpoint + "/v1/sync/user");
      assert.equal(init.body, userRequest(requestId, "0"));
      assert.equal(init.method, "POST");
      assert.equal(init.headers.Authorization, "Bearer test");
      assert.equal(init.redirect, "error");
      return new Response(JSON.stringify(page), { headers });
    },
    () => requestId,
  );
  assert.equal((await http.user("0", signal)).nextCursor, event.cursor);
  for (const [status, code, kind] of [
    [401, "AUTH_TOKEN_EXPIRED", "authentication"],
    [401, "AUTH_SESSION_REVOKED", "authentication"],
    [403, "AUTHORIZATION_DENIED", "unavailable"],
    [500, "UNKNOWN", "transport"],
  ]) {
    const failure = { requestId, error: { code, message: "failed" } };
    const rejected = new SyncHttp(
      endpoint,
      session,
      async () => new Response(JSON.stringify(failure), { status, headers }),
      () => requestId,
    );
    await assert.rejects(
      rejected.conversation(conversationId, 0n, signal),
      (e) => e instanceof SyncFailure && e.kind === kind && (status !== 401 || e.code === code),
    );
  }
});
