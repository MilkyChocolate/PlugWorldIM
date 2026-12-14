import { test } from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { GroupHttp, GroupFailure } from "../dist/group/http.js";
import { WireFailure } from "../dist/send/wire.js";

const {
  users: { A, B, C },
} = JSON.parse(await readFile(new URL("../../../../contracts/fixtures/group/members.json", import.meta.url)));
const base = "https://localhost:8443";
const requestId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const conversationId = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
const createdAt = "2026-12-14T12:00:00Z";
const signal = new AbortController().signal;
const group = (fetcher, actor = A) => new GroupHttp(base, actor, "test", fetcher);
const response = (data, status = 200) =>
  new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
const receipt = (addedMemberUserIds) => ({ requestId, conversationId, createdAt, addedMemberUserIds });
const failure = (requestId, status, code) =>
  response({ requestId, error: { code, message: "Rejected" } }, status);
const member = (userId) => ({
  conversationId,
  createdBy: A,
  createdAt,
  kind: "GROUP",
  member: {
    user: { userId, username: "user", displayName: "User" },
    role: userId === A ? "OWNER" : "MEMBER",
    joinedAt: createdAt,
  },
});
const members = [A, B, C].map(member);
const terminal = { afterConversationId: "", afterMemberUserId: "" };
const page = (requestId, items, hasMore = false) =>
  response({
    requestId,
    items,
    hasMore,
    next: hasMore
      ? { afterConversationId: conversationId, afterMemberUserId: items.at(-1).member.user.userId }
      : terminal,
  });
const request = (input, init) => {
  const url = new URL(input);
  assert.equal(url.origin, base);
  assert.equal(url.pathname, "/v1/conversations");
  assert.equal(init.method, "GET");
  assert.equal(init.body, undefined);
  assert.equal(init.headers.Authorization, "Bearer test");
  assert.equal(url.searchParams.get("limit"), "100");
  return url.searchParams;
};

test("create, invite, immutable replays and empty successful additions match the group contract", async () => {
  const calls = [];
  const http = group(async (url, init) => {
    assert.equal(init.method, "POST");
    assert.equal(init.headers.Authorization, "Bearer test");
    const body = JSON.parse(init.body);
    calls.push([url, body]);
    if (url === base + "/v1/groups") return response(receipt([A, B]), 201);
    assert.equal(url, base + "/v1/groups/" + conversationId + "/members");
    if (body.requestId === requestId) return response(receipt([C]));
    return response({ ...receipt([]), requestId: body.requestId });
  });
  assert.deepEqual(await http.mutate(requestId, [B], signal), receipt([A, B]));
  assert.deepEqual(await http.mutate(requestId.toUpperCase(), [B, B], signal), receipt([A, B]));
  assert.deepEqual(calls[0], calls[1]);
  assert.deepEqual(
    await http.mutate(requestId, [C.toUpperCase(), B, C], signal, conversationId.toUpperCase()),
    receipt([C]),
  );
  assert.deepEqual(await http.mutate(requestId, [B, C], signal, conversationId), receipt([C]));
  assert.deepEqual(calls[2], calls[3]);
  assert.deepEqual(calls[2][1], { requestId, memberUserIds: [B, C] });
  const noop = await http.mutate(crypto.randomUUID(), [C], signal, conversationId);
  assert.deepEqual(noop.addedMemberUserIds, []);
});

test("reject invalid raw targets and an empty invite conversation before dispatch", async () => {
  const http = group(() => assert.fail("unexpected mutation"), C.toUpperCase());
  for (const ids of [[], Array(101).fill(A), [C], ["invalid"]])
    await assert.rejects(http.mutate(requestId, ids, signal), WireFailure);
  await assert.rejects(http.mutate(requestId, [B], signal, ""), WireFailure);
});

test("correlated 400, 401, 403, 409 and unconfirmed 500 retain their status-specific codes", async () => {
  for (const [status, code, kind] of [
    [400, "VALIDATION_FAILED", "rejected"],
    [401, "AUTH_TOKEN_EXPIRED", "authentication"],
    [403, "AUTHORIZATION_DENIED", "rejected"],
    [409, "GROUP_REQUEST_CONFLICT", "rejected"],
    [500, "INTERNAL_SERVER_ERROR", "transport"],
  ]) {
    const http = group(async () => failure(requestId, status, code));
    await assert.rejects(
      http.mutate(requestId, [B], signal),
      (e) => e instanceof GroupFailure && e.code === code && e.kind === kind,
    );
  }
  for (const fetcher of [
    async () => failure(B, 409, "GROUP_REQUEST_CONFLICT"),
    async () =>
      response({ requestId, error: { code: "VALIDATION_FAILED", message: "bad", violations: [] } }, 400),
    async () => response({ ...receipt([A, B]), requestId: C }, 201),
    async () => response(receipt([B, A]), 201),
    async () => response(receipt([A, B]), 200),
  ])
    await assert.rejects(group(fetcher).mutate(requestId, [B], signal), { kind: "protocol" });
  await assert.rejects(
    group(async () => response(receipt([C]))).mutate(requestId, [B], signal, conversationId),
    { kind: "protocol" },
  );
});

test("a vanished boundary discards partial rows and restarts with both cursors absent", async () => {
  const boundaries = [];
  const http = group(async (input, init) => {
    const q = request(input, init);
    const key = q.get("requestId");
    boundaries.push([q.get("afterConversationId"), q.get("afterMemberUserId")]);
    switch (boundaries.length) {
      case 1:
        return page(key, [members[0]], true);
      case 2:
        return failure(key, 400, "VALIDATION_FAILED");
      case 3:
        return page(key, members.slice(0, 2), true);
      case 4:
        return page(key, members.slice(2));
      default:
        assert.fail("unexpected restart");
    }
  }, C);
  assert.deepEqual(await http.allMembers(signal), members);
  assert.deepEqual(boundaries, [
    [null, null],
    [conversationId, A],
    [null, null],
    [conversationId, B],
  ]);
});

test("repeated boundary invalidation, first-page errors and cancellation never publish partial rows", async () => {
  let count = 0;
  const retry = group(async (input, init) => {
    const q = request(input, init),
      key = q.get("requestId");
    count++;
    return q.has("afterConversationId")
      ? failure(key, 400, "VALIDATION_FAILED")
      : page(key, [members[0]], true);
  });
  await assert.rejects(retry.allMembers(signal), { kind: "rejected", code: "VALIDATION_FAILED" });
  assert.equal(count, 4);
  const first = group(async (input, init) => {
    count++;
    return failure(request(input, init).get("requestId"), 400, "VALIDATION_FAILED");
  });
  await assert.rejects(first.allMembers(signal), { kind: "rejected" });
  await assert.rejects(first.allMembers(AbortSignal.abort()), { kind: "transport" });
  assert.equal(count, 5);
});

test("cross-page ordering, metadata, actor visibility and terminal continuation are enforced", async () => {
  for (const end of [
    (key) => page(key, [members[0]]),
    (key) => page(key, [{ ...members[1], createdBy: B }]),
    (key) => page(key, [members[1]]),
    (key) =>
      response({
        requestId: key,
        items: members.slice(1),
        hasMore: false,
        next: { ...terminal, afterMemberUserId: B },
      }),
  ]) {
    const http = group(async (input, init) => {
      const q = request(input, init),
        key = q.get("requestId");
      return q.has("afterConversationId") ? end(key) : page(key, [members[0]], true);
    }, C);
    await assert.rejects(http.allMembers(signal), { kind: "protocol" });
  }
});
