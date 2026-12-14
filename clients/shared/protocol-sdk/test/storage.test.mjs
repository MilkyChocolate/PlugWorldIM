import { test } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { Repository } from "../dist/storage/repository.js";
import { v1, v2, v3 } from "../dist/storage/schema.js";
import { readFile } from "node:fs/promises";
import { WireFailure } from "../dist/send/wire.js";

const id = (n) => "00000000-0000-4000-8000-" + String(n).padStart(12, "0");
const actor = id(1),
  target = id(2),
  conversationId = id(3),
  requestId = id(4);
const createdAt = "2026-12-14T12:00:00Z";
const local = { conversationId, requestId, senderId: actor, content: { kind: "TEXT", text: " \n " } };
const ack = { status: "committed", conversationId, messageId: id(5), seq: 1n, createdAt };
const message = { ...local, messageId: ack.messageId, seq: ack.seq, createdAt };
const event = {
  eventId: id(6),
  cursor: "opaqueA",
  kind: "friend.changed",
  subjectId: conversationId,
  revision: 9007199254740993n,
};
const second = { ...event, eventId: id(7), cursor: "opaqueB", kind: "conversation.changed", revision: 1 };
const page = (...events) => ({
  syncVersion: "1.0",
  type: "sync.user.page",
  requestId,
  events,
  nextCursor: events.at(-1).cursor,
  hasMore: false,
});
const user = { userId: target, username: "alice", displayName: "Alice" };
const friends = [{ user, friendshipId: conversationId, directConversationId: conversationId }];
const members = [actor, target].map((userId) => ({
  conversationId,
  kind: "DIRECT",
  createdBy: actor,
  createdAt,
  member: {
    user: { ...user, userId, username: userId === target ? "alice" : "bob" },
    role: "MEMBER",
    joinedAt: createdAt,
  },
}));

// Mirrors the native transaction boundary with real SQLite, including row-count assertions.
function database(t) {
  const connection = new DatabaseSync(":memory:");
  t.after(() => connection.close());
  return {
    connection,
    async query(sql, binds) {
      const statement = connection.prepare(sql);
      statement.setReadBigInts(true);
      return statement
        .all(...binds)
        .map((row) => Object.values(row).map((value) => (value === null ? null : String(value))));
    },
    async transaction(steps) {
      connection.exec("BEGIN");
      try {
        for (const [sql, binds, expected] of steps) {
          const { changes } = connection.prepare(sql).run(...binds);
          if (expected !== null && changes !== expected) throw new Error("Storage statement rejected");
        }
        connection.exec("COMMIT");
      } catch (error) {
        connection.exec("ROLLBACK");
        throw error;
      }
    },
  };
}

async function setup(t) {
  const repo = new Repository(database(t));
  await repo.initialize();
  return repo;
}

test("v1 and v2 SQLite migrations preserve existing history and reject unknown versions", async (t) => {
  for (const initial of [v1, [...v1, ...v2]]) {
    const db = database(t);
    await db.transaction(initial);
    const repo = new Repository(db);
    await repo.localSend(local);
    await repo.initialize();
    await repo.initialize();
    assert.deepEqual(await db.query("PRAGMA user_version", []), [["4"]]);
    assert.equal((await repo.messages(conversationId))[0][2], local.content.text);
    assert.equal(await repo.cursor(), "0");
    db.connection.exec("PRAGMA user_version=99");
    await assert.rejects(repo.initialize(), /Unsupported/);
  }
});

test("v3 to v4 preserves committed messages, snapshots, original event IDs, revisions and cursor", async (t) => {
  const db = database(t);
  await db.transaction([...v1, ...v2, ...v3]);
  const old = new Repository(db);
  await old.syncMessages([message]);
  await db.transaction([
    ["INSERT INTO snapshots VALUES(?,?,?)", [event.kind, actor, JSON.stringify(friends)], 1],
    ["INSERT INTO snapshots VALUES(?,?,?)", [second.kind, actor, JSON.stringify(members)], 1],
    [
      "INSERT INTO user_events VALUES(?,?,?,?,?)",
      [second.eventId, second.cursor, second.kind, second.subjectId, "1"],
      1,
    ],
    ["INSERT INTO user_state VALUES(?,?,?)", [second.kind, conversationId, "1"], 1],
    ["UPDATE user_cursor SET cursor=?", [second.cursor], 1],
  ]);
  const repo = new Repository(db);
  await repo.initialize();
  assert.deepEqual(await db.query("PRAGMA user_version", []), [["4"]]);
  assert.deepEqual(await repo.friends(), friends);
  assert.equal(await repo.friendsVersion(), "0");
  assert.deepEqual(await repo.members(), members);
  assert.equal(await repo.membersVersion(), "0");
  assert.equal(await repo.cursor(), second.cursor);
  assert.equal(await repo.contiguous(conversationId), 1n);
  assert.equal((await repo.messages(conversationId))[0][0], requestId);
  assert.deepEqual(await db.query("SELECT event_id,user_id FROM user_events", []), [[second.eventId, null]]);
  assert.deepEqual(await db.query("SELECT * FROM user_state", []), [[second.kind, conversationId, "1"]]);
});

test("failed v4 migration leaves a usable v3 database and can be retried", async (t) => {
  const db = database(t);
  await db.transaction([...v1, ...v2, ...v3]);
  const repo = new Repository(db);
  await repo.localSend(local);
  const failing = new Repository({
    ...db,
    transaction: (steps) => db.transaction([...steps, ["INSERT INTO absent_table VALUES(1)", [], 1]]),
  });
  await assert.rejects(failing.initialize(), /no such table/);
  assert.deepEqual(await db.query("PRAGMA user_version", []), [["3"]]);
  assert.equal((await repo.messages(conversationId))[0][0], requestId);
  await repo.initialize();
  assert.deepEqual(await db.query("PRAGMA user_version", []), [["4"]]);
});

const {
  users: { A, B, C },
} = JSON.parse(await readFile(new URL("../../../../contracts/fixtures/group/members.json", import.meta.url)));
const group = (chat = conversationId) =>
  [A, B, C].map((userId) => ({
    conversationId: chat,
    kind: "GROUP",
    createdAt,
    createdBy: A,
    member: { role: userId === A ? "OWNER" : "MEMBER", user: { ...user, userId }, joinedAt: createdAt },
  }));
function affected(n, userId, revision, subjectId = conversationId) {
  return {
    kind: "membership.changed",
    eventId: id(60 + n),
    cursor: "member" + n,
    subjectId,
    userId,
    revision,
  };
}

test("member revisions are independent per account, conversation and user, with stale events deduplicated", async (t) => {
  const repo = await setup(t),
    other = await setup(t);
  const first = affected(1, B, 9007199254740993n),
    added = affected(2, C, 1),
    older = affected(3, B, 4);
  await repo.userPage(page(first), "0", false, { actor: A, members: group().slice(0, 2) });
  await repo.userPage(page(added), first.cursor, false, { actor: A, members: group() });
  const version = await repo.membersVersion();
  await repo.userPage(page(older), added.cursor, false, { actor: A, members: group().slice(0, 2) });
  assert.equal(await repo.membersVersion(), version);
  assert.deepEqual(await repo.members(), group());
  await assert.rejects(
    repo.userPage(page(first), older.cursor, false, { actor: A, members: group() }),
    /UNIQUE/,
  );
  assert.equal(await repo.cursor(), older.cursor);
  const nextChat = id(55),
    next = affected(4, B, 1, nextChat);
  await repo.userPage(page(next, second), older.cursor, false, {
    actor: A,
    members: [...group(), ...group(nextChat)],
  });
  assert.deepEqual(
    await repo.db.query("SELECT conversation_id,user_id,revision FROM membership_state ORDER BY 1,2", []),
    [
      [conversationId, B, "9007199254740993"],
      [conversationId, C, "1"],
      [nextChat, B, "1"],
    ],
  );
  assert.deepEqual(await repo.db.query("SELECT * FROM user_state", []), [[second.kind, conversationId, "1"]]);
  assert.deepEqual(await repo.db.query("SELECT user_id FROM user_events WHERE event_id=?", [added.eventId]), [
    [C],
  ]);
  assert.deepEqual(await repo.conversationIds(), [conversationId, nextChat]);
  await other.userPage(page(first), "0", false, { actor: C, members: group() });
  assert.deepEqual(await other.members(), group());
  assert.equal(await other.cursor(), first.cursor);
});

test("membership failure rolls back snapshots, revisions, event IDs and progress, then retry succeeds", async (t) => {
  const repo = await setup(t);
  const change = affected(1, C, 9223372036854775807n);
  const pending = page(second, change);
  for (const rows of [undefined, [], group().slice(0, 2), group(id(55))]) {
    await assert.rejects(repo.userPage(pending, "0", false, { actor: A, members: rows }), WireFailure);
  }
  await assert.rejects(repo.userPage(pending, "0", true, { actor: A, members: group() }), /no such table/);
  for (const table of ["membership_state", "user_events", "user_state", "snapshots"])
    assert.deepEqual(await repo.db.query("SELECT * FROM " + table, []), []);
  assert.equal(await repo.cursor(), "0");
  await repo.userPage(pending, "0", false, { actor: A, members: group() });
  assert.equal(await repo.cursor(), change.cursor);
  assert.deepEqual(await repo.db.query("SELECT user_id,revision FROM membership_state", []), [
    [C, "9223372036854775807"],
  ]);
});

test("an independent refresh cannot race a user page or cross account boundaries", async (t) => {
  const repo = await setup(t);
  const before = await repo.membersVersion();
  await repo.replaceMembers(A, group().slice(0, 2), before);
  assert.equal(await repo.cursor(), "0");
  const after = await repo.membersVersion();
  assert.notEqual(after, before);
  await assert.rejects(repo.replaceMembers(C, group(), after), /rejected/);
  const added = affected(1, C, 1);
  await assert.rejects(
    repo.userPage(page(added), "0", false, { actor: A, members: group(), memberVersion: before }),
    /rejected/,
  );
  assert.equal(await repo.cursor(), "0");
  await repo.userPage(page(added), "0", false, { actor: A, members: group(), memberVersion: after });
  await assert.rejects(repo.replaceMembers(A, group().slice(0, 2), after), /rejected/);
  assert.deepEqual(await new Repository(repo.db).members(), group());
  assert.equal(await repo.cursor(), added.cursor);
});

test("reopening an account recovers only its interrupted sends and allows an exact retry", async (t) => {
  const first = await setup(t),
    other = await setup(t);
  await other.localSend(local);
  await first.syncMessages([message]);
  const pending = { ...local, requestId: id(41) };
  await first.localSend(pending);
  await first.localSend({ ...local, conversationId: id(42) });

  const reopened = new Repository(first.db);
  await reopened.initialize();
  await reopened.recoverPending();
  await reopened.recoverPending();
  assert.deepEqual(await reopened.messages(conversationId), [
    [requestId, actor, local.content.text, "SENT", ack.messageId, "1", createdAt],
    [pending.requestId, actor, pending.content.text, "FAILED", null, null, null],
  ]);
  assert.equal((await reopened.messages(id(42)))[0][3], "FAILED");
  assert.equal((await other.messages(conversationId))[0][3], "SENDING");
  await reopened.localSend(pending);
  const rows = await reopened.messages(conversationId);
  assert.equal(rows.length, 2);
  assert.equal(rows[1][3], "SENDING");
  assert.equal(await reopened.contiguous(conversationId), 1n);
});

test("local retry, realtime, ACK and history converge once without losing the original request", async (t) => {
  const repo = await setup(t);
  await repo.localSend(local);
  await repo.markFailed(conversationId, requestId);
  await repo.localSend(local);
  const { requestId: _, ...realtime } = message;
  await repo.realtime(realtime);
  await repo.committedAck(requestId, ack);
  await repo.committedAck(requestId, ack);
  await repo.syncMessages([message]);
  await repo.realtime(realtime);
  await repo.markFailed(conversationId, requestId);
  assert.deepEqual(await repo.messages(conversationId), [
    [requestId, actor, local.content.text, "SENT", ack.messageId, "1", createdAt],
  ]);
  assert.equal(await repo.contiguous(conversationId), 1n);
  await assert.rejects(repo.localSend({ ...local, content: { kind: "TEXT", text: "changed" } }), /rejected/);
  await assert.rejects(repo.committedAck(requestId, { ...ack, seq: 2n }), /rejected/);
  await assert.rejects(repo.committedAck(id(99), ack), /rejected/);
  assert.equal(await repo.contiguous(conversationId), 1n);
});

test("a push racing a lost ACK remains in range until history attaches the original request", async (t) => {
  const repo = await setup(t);
  await repo.localSend(local);
  const { requestId: _, ...realtime } = message;
  await repo.realtime(realtime);
  await repo.markFailed(conversationId, requestId);
  assert.equal(await repo.contiguous(conversationId), 0n);
  await repo.syncMessages([message]);
  assert.equal(await repo.contiguous(conversationId), 1n);
  assert.deepEqual(await repo.messages(conversationId), [
    [requestId, actor, local.content.text, "SENT", ack.messageId, "1", createdAt],
  ]);
});

test("out-of-order push cannot jump a gap, failed history insert and progress roll back together", async (t) => {
  const repo = await setup(t);
  await repo.realtime({ ...message, messageId: id(9), seq: 2 });
  assert.equal(await repo.contiguous(conversationId), 0n);
  await assert.rejects(repo.syncMessages([message], true), /no such table/);
  assert.equal((await repo.messages(conversationId)).length, 1);
  assert.equal(await repo.contiguous(conversationId), 0n);
  await repo.syncMessages([message]);
  assert.equal(await repo.contiguous(conversationId), 2n);
  await assert.rejects(
    repo.syncMessages([
      { ...message, seq: 3, messageId: id(8), requestId: id(8) },
      { ...message, senderId: target },
    ]),
    /rejected/,
  );
  assert.equal((await repo.messages(conversationId)).length, 2);
  assert.equal(await repo.contiguous(conversationId), 2n);
});

test("SQLite preserves large sequences and rejects unsafe number values", async (t) => {
  const repo = await setup(t);
  for (const [i, seq] of [9007199254740993n, 9223372036854775807n].entries()) {
    await repo.syncMessages([{ ...message, seq, messageId: id(10 + i), requestId: id(20 + i) }]);
    assert.equal((await repo.messages(conversationId))[i][5], seq.toString());
  }
  await assert.rejects(repo.syncMessages([{ ...message, seq: 9007199254740992 }]), /bigint/);
  await assert.rejects(repo.syncMessages([{ ...message, seq: 9223372036854775808n }]), /outside/);
  assert.equal(await repo.contiguous(conversationId), 0n);
});

test("standalone friend snapshots survive reopening without acknowledging events or advancing progress", async (t) => {
  const repo = await setup(t);
  assert.equal(await repo.friendsVersion(), "-1");
  await repo.replaceFriends(actor, friends, "-1");
  const reopened = new Repository(repo.db);
  await reopened.initialize();
  assert.deepEqual(await reopened.friends(), friends);
  assert.equal(await reopened.friendsVersion(), "0");
  assert.equal(await reopened.cursor(), "0");
  assert.equal(await reopened.membersVersion(), "-1");
  for (const table of ["user_events", "user_state", "membership_state"])
    assert.deepEqual(await repo.db.query("SELECT * FROM " + table, []), []);
  await reopened.replaceFriends(actor, [], "0");
  assert.deepEqual(await repo.friends(), []);
  assert.equal(await repo.friendsVersion(), "1");
  assert.deepEqual(await repo.db.query("PRAGMA user_version", []), [["4"]]);
});

test("manual refresh rejects a foreign account and invalid friend lists without losing the cache", async (t) => {
  const repo = await setup(t);
  await repo.replaceMembers(actor, members, "-1");
  await assert.rejects(repo.replaceFriends(id(9), friends, "-1"), /rejected/);
  await repo.replaceFriends(actor, friends, "-1");
  const extra = {
    user: { ...user, userId: id(8), username: "carol" },
    friendshipId: id(9),
    directConversationId: id(9),
  };
  for (const list of [
    [friends[0], { ...extra, user: { ...extra.user, userId: actor } }],
    [friends[0], { ...extra, user }],
    [friends[0], { ...friends[0], user: extra.user }],
    [extra, friends[0]],
    [friends[0], { ...extra, directConversationId: id(10) }],
  ])
    await assert.rejects(repo.replaceFriends(actor, list, "0"), WireFailure);
  await assert.rejects(repo.replaceFriends(id(9), [], "0"), /rejected/);
  assert.deepEqual(await repo.friends(), friends);
  assert.equal(await repo.friendsVersion(), "0");
  assert.deepEqual(await repo.members(), members);
  assert.equal(await repo.cursor(), "0");
});

test("a later friend refresh invalidates stale reads and rolls back an entire mixed sync page", async (t) => {
  const repo = await setup(t);
  const before = await repo.friendsVersion();
  await repo.replaceFriends(actor, friends, before);
  const after = await repo.friendsVersion();
  await assert.rejects(repo.replaceFriends(actor, [], before), /rejected/);
  const mixed = page(event, second);
  const snapshots = { actor, friends, members, memberVersion: "-1" };
  await assert.rejects(repo.userPage(mixed, "0", false, { ...snapshots, friendVersion: before }), /rejected/);
  assert.equal(await repo.cursor(), "0");
  assert.equal(await repo.membersVersion(), "-1");
  assert.deepEqual(await repo.db.query("SELECT * FROM user_events", []), []);
  assert.deepEqual(await repo.db.query("SELECT * FROM user_state", []), []);
  await repo.userPage(mixed, "0", false, { ...snapshots, friendVersion: after });
  await assert.rejects(repo.replaceFriends(actor, [], after), /rejected/);
  assert.deepEqual(await repo.friends(), friends);
  assert.deepEqual(await repo.members(), members);
  assert.equal(await repo.cursor(), second.cursor);
});

test("conversation and membership pages leave an in-flight friend refresh valid", async (t) => {
  const repo = await setup(t);
  await repo.replaceFriends(actor, friends, "-1");
  const before = await repo.friendsVersion();
  const membership = {
    ...second,
    eventId: id(8),
    cursor: "opaqueC",
    kind: "membership.changed",
    userId: target,
  };
  await repo.userPage(page(second, membership), "0", false, {
    actor,
    friends: [],
    friendVersion: "-1",
    members,
  });
  assert.deepEqual(await repo.friends(), friends);
  assert.equal(await repo.friendsVersion(), before);
  await repo.replaceFriends(actor, [], before);
  assert.deepEqual(await repo.members(), members);
  assert.equal(await repo.cursor(), membership.cursor);
});

test("friend and DIRECT events on separate pages commit independent full snapshots and revisions", async (t) => {
  const repo = await setup(t);
  const other = await setup(t);
  await repo.userPage(page(event), "0", false, { actor, friends });
  assert.deepEqual(await repo.friends(), friends);
  assert.deepEqual(await repo.members(), []);
  assert.equal(await repo.cursor(), event.cursor);
  await repo.userPage(page(second), event.cursor, false, { actor, members });
  assert.deepEqual(await repo.members(), members);
  assert.equal(await repo.cursor(), second.cursor);
  assert.equal(await other.cursor(), "0");
  assert.deepEqual(await other.friends(), []);
  assert.deepEqual(await other.members(), []);
  assert.deepEqual(await repo.db.query("SELECT kind,revision FROM user_state ORDER BY kind", []), [
    [second.kind, "1"],
    [event.kind, event.revision.toString()],
  ]);
  await assert.rejects(repo.userPage(page(event), "0", false, { actor, friends }), /rejected/);
  await assert.rejects(repo.userPage(page(event), second.cursor, false, { actor, friends }), /UNIQUE/);
  assert.equal(await repo.cursor(), second.cursor);
});

test("missing snapshots, member identity, self membership, ordering and inconsistent metadata all block progress", async (t) => {
  const repo = await setup(t);
  for (const snapshots of [
    undefined,
    { actor },
    { actor, friends },
    { actor, members },
    { actor, friends: [], members },
    { actor, friends, members: members.slice(1) },
    { actor, friends, members: [members[0]] },
    { actor, friends, members: members.toReversed() },
    { actor, friends, members: [members[0], { ...members[1], createdBy: target }] },
    {
      actor,
      friends,
      members: [
        members[0],
        { ...members[1], member: { ...members[1].member, user: { ...user, userId: id(8) } } },
      ],
    },
    { actor: id(8), friends, members },
  ])
    await assert.rejects(repo.userPage(page(event, second), "0", false, snapshots), WireFailure);
  await assert.rejects(
    repo.userPage(page({ ...event, kind: "membership.changed" }), "0", false, { actor, members }),
    WireFailure,
  );
  assert.deepEqual(await repo.friends(), []);
  assert.equal(await repo.cursor(), "0");
});

test("database failure during cursor update rolls back snapshots, revisions and deduplication before retry", async (t) => {
  const repo = await setup(t);
  repo.db.connection.exec(
    "CREATE TRIGGER fail_cursor BEFORE UPDATE OF cursor ON user_cursor WHEN NEW.cursor <> OLD.cursor BEGIN SELECT RAISE(ABORT,'test rollback'); END",
  );
  await assert.rejects(
    repo.userPage(page(event, second), "0", false, { actor, friends, members }),
    /test rollback/,
  );
  assert.equal(await repo.cursor(), "0");
  for (const table of ["snapshots", "user_events", "user_state"])
    assert.deepEqual(await repo.db.query("SELECT * FROM " + table, []), []);
  repo.db.connection.exec("DROP TRIGGER fail_cursor");
  await repo.userPage(page(event, second), "0", false, { actor, friends, members });
  assert.equal(await repo.cursor(), second.cursor);
  assert.deepEqual(await repo.friends(), friends);
  assert.deepEqual(await repo.members(), members);
});

test("stale revisions never overwrite a newer snapshot and account mismatch fails atomically", async (t) => {
  const repo = await setup(t);
  await repo.userPage(page(event), "0", false, { actor, friends });
  const stale = { ...event, revision: 1, eventId: id(9), cursor: "older" };
  const changed = [{ ...friends[0], user: { ...user, displayName: "changed" } }];
  await repo.userPage(page(stale), event.cursor, false, { actor, friends: changed });
  assert.deepEqual(await repo.friends(), friends);
  const newer = { ...event, revision: 9223372036854775807n, eventId: id(10), cursor: "newer" };
  await assert.rejects(
    repo.userPage(page(newer), stale.cursor, false, { actor: id(11), friends: changed }),
    /rejected/,
  );
  assert.equal(await repo.cursor(), stale.cursor);
  assert.deepEqual(await repo.friends(), friends);
  await repo.userPage(page(newer), stale.cursor, false, { actor, friends: changed });
  assert.deepEqual(await repo.friends(), changed);
});

test("a full page of 100 events commits once and an overlong page cannot change the cursor", async (t) => {
  const repo = await setup(t);
  const events = Array.from({ length: 100 }, (_, i) => ({
    ...event,
    eventId: id(i + 100),
    cursor: "token" + i,
    revision: i + 1,
  }));
  await repo.userPage(page(...events), "0", false, { actor, friends });
  assert.equal(await repo.cursor(), "token99");
  assert.deepEqual(await repo.db.query("SELECT revision FROM user_state", []), [["100"]]);
  await assert.rejects(
    repo.userPage(page(...events, event), "token99", false, { actor, friends }),
    WireFailure,
  );
  assert.equal(await repo.cursor(), "token99");
});
