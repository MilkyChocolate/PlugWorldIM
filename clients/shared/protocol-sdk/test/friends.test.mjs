import { test } from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { FriendHttp, FriendFailure } from "../dist/friend/http.js";
import { WireFailure } from "../dist/send/wire.js";
import { MAX_RESPONSE } from "../dist/http.js";

const api = JSON.parse(
  await readFile(new URL("../../../../contracts/http/friends.openapi.json", import.meta.url)),
);
const actor = "ffffffff-ffff-4fff-8fff-ffffffffffff";
const target = "00000000-0000-4000-8000-000000000001";
const conversation = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const id = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
const endpoint = "https://localhost:8443";
const signal = new AbortController().signal;
const headers = { "Cache-Control": "no-store", "Content-Type": "application/json; charset=UTF-8" };
const friend = {
  user: { userId: target, username: "Alice", displayName: "A" },
  friendshipId: conversation,
  directConversationId: conversation,
};
const receipt = {
  friendshipId: conversation,
  directConversationId: conversation,
  normalizedPair: { lowUserId: target, highUserId: actor },
  memberUserIds: [target, actor],
  created: true,
};
const client = (fetcher) => new FriendHttp(endpoint, actor, "test", fetcher);
const response = (value, status = 200) => new Response(JSON.stringify(value), { status, headers });
const protocol = (e) => e instanceof FriendFailure && e.kind === "protocol";

test("GET full list and PUT create/replay use the OpenAPI paths with Bearer only", async () => {
  const calls = [];
  const http = client(async (url, init) => {
    calls.push([url, init.method]);
    assert.equal(init.body, undefined);
    assert.deepEqual(init.headers, { Authorization: "Bearer test" });
    assert.equal(init.redirect, "error");
    assert.equal(init.credentials, "omit");
    assert.equal(init.signal, signal);
    if (init.method === "GET") return response({ friends: [friend] });
    return calls.length === 2 ? response(receipt, 201) : response({ ...receipt, created: false });
  });
  assert.deepEqual(await http.list(signal), [friend]);
  assert.deepEqual(await http.add(target, signal), receipt);
  assert.deepEqual(await http.add(target, signal), { ...receipt, created: false });
  const [get] = Object.keys(api.paths).filter((p) => api.paths[p].get);
  const [put] = Object.keys(api.paths).filter((p) => api.paths[p].put);
  const add = [endpoint + put.replace("{friendUserId}", target), "PUT"];
  assert.deepEqual(calls, [[endpoint + get, "GET"], add, add]);
});

test("list accepts a real empty snapshot, rejects unknown fields, unsorted rows, duplicates and mismatched aliases", async () => {
  assert.deepEqual(await client(async () => response({ friends: [] })).list(signal), []);
  const other = {
    ...friend,
    friendshipId: id,
    directConversationId: id,
    user: { ...friend.user, userId: id, username: "Bob" },
  };
  for (const friends of [
    [friend, friend],
    [other, friend],
    [{ ...friend, directConversationId: id }],
    [{ ...friend, extra: 1 }],
    [friend, { ...other, friendshipId: conversation, directConversationId: conversation }],
    [{ ...friend, user: { ...friend.user, userId: actor } }],
  ])
    await assert.rejects(client(async () => response({ friends })).list(signal), protocol);
});

test("PUT rejects incorrect creation status, actor, order, duplicate member or mismatched DIRECT", async () => {
  for (const changes of [
    { created: false },
    { friendshipId: id },
    { memberUserIds: [actor, target] },
    { memberUserIds: [target, target] },
    { memberUserIds: [target, id] },
    { normalizedPair: { lowUserId: actor, highUserId: target } },
  ])
    await assert.rejects(
      client(async () => response({ ...receipt, ...changes }, 201)).add(target, signal),
      protocol,
    );
  await assert.rejects(client(async () => response(receipt, 200)).add(target, signal), protocol);
  await assert.rejects(client(async () => response(receipt, 201)).add(actor, signal), protocol);
});

test("all declared HTTP failure codes propagate without exposing response text", async () => {
  for (const path of Object.values(api.paths)) {
    for (const [status, schema] of Object.entries((path.get ?? path.put).responses)) {
      for (const code of schema["x-error-codes"] ?? []) {
        const http = client(async () =>
          response({ requestId: id, error: { code, message: "internal detail" } }, Number(status)),
        );
        await assert.rejects(
          path.get ? http.list(signal) : http.add(target, signal),
          (e) =>
            e instanceof FriendFailure &&
            e.kind === (status === "401" ? "authentication" : "rejected") &&
            e.code === code &&
            !e.message.includes("internal detail"),
        );
      }
    }
  }
});

test("500 without JSON and transport errors do not become empty friends", async () => {
  for (const fetcher of [
    async () => new Response("failure", { status: 500 }),
    async () => {
      throw new TypeError();
    },
  ])
    await assert.rejects(client(fetcher).list(signal), { kind: "transport" });
  const unknown = new Error("unexpected");
  await assert.rejects(
    client(async () => {
      throw unknown;
    }).list(signal),
    (e) => e === unknown,
  );
});

test("reject malformed errors, truncated responses, bad UTF-8 and missing no-store", async () => {
  for (const make of [
    () => response({ error: { message: "bad", code: "UNKNOWN" }, requestId: id }, 401),
    () => response({ error: { message: "bad", code: "VALIDATION_FAILED" } }, 400),
    () => new Response('{"friends":[]', { headers }),
    () => new Response('{"friends":[],"friends":[]}', { headers }),
    () => new Response(new Uint8Array([0xc3]), { headers }),
    () => new Response('{"friends":[]}', { headers: { "Content-Type": "application/json" } }),
  ])
    await assert.rejects(client(make).list(signal), protocol);
});

test("body stream limits and read errors reject a partially received snapshot", async () => {
  let cancelled = false;
  const oversized = new ReadableStream({
    start(controller) {
      controller.enqueue(new Uint8Array(MAX_RESPONSE + 1));
    },
    cancel() {
      cancelled = true;
    },
  });
  await assert.rejects(client(async () => new Response(oversized, { headers })).list(signal), protocol);
  assert.equal(cancelled, true);
  const partial = new ReadableStream({
    start(controller) {
      controller.enqueue(new TextEncoder().encode('{"friends":[]}'));
    },
    pull(controller) {
      controller.error(new TypeError("truncated"));
    },
  });
  await assert.rejects(client(async () => new Response(partial, { headers })).list(signal), {
    kind: "transport",
  });
});

test("invalid endpoints and malformed UUIDs cannot send a credentialed request", async () => {
  for (const url of [
    "http://localhost",
    endpoint + "/x",
    endpoint + "?q=1",
    "https://name@localhost",
    endpoint + "#frag",
  ])
    assert.throws(() => new FriendHttp(url, actor, "test"), WireFailure);
  await assert.rejects(client(() => assert.fail("unexpected HTTP")).add("bad/target", signal), protocol);
});
