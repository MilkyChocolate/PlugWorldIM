import { DatabaseSync } from "node:sqlite";
import { strict as assert } from "node:assert";
import { Repository } from "../build/shared/protocol-sdk/src/storage/repository.js";
import { SendStorageFailure } from "../build/desktop/src/application/send.js";

export const id = (n) => String(n).padStart(8, "0") + "-aaaa-4000-8000-000000000001";
export const actor = id(1),
  peer = id(2),
  chat = id(3);
export const session = {
  userId: actor,
  sessionId: id(4),
  sessionEpoch: 9007199254740993n,
  accessToken: "test-only",
};
export const time = "2026-01-01T00:00:00Z";
export const friend = {
  user: { userId: peer, username: "bob", displayName: "Bob" },
  friendshipId: chat,
  directConversationId: chat,
};
export const members = [{ userId: actor, username: "amy", displayName: "Amy" }, friend.user].map((user) => ({
  conversationId: chat,
  kind: "DIRECT",
  createdBy: actor,
  createdAt: time,
  member: { user, role: "MEMBER", joinedAt: time },
}));
export function page(kind = "friend.changed", n = 1) {
  return {
    syncVersion: "1.0",
    type: "sync.user.page",
    requestId: id(20 + n),
    events: [{ eventId: id(30 + n), cursor: "opaque" + n, kind, subjectId: chat, revision: 1 }],
    nextCursor: "opaque" + n,
    hasMore: false,
  };
}
export const message = {
  conversationId: chat,
  senderId: actor,
  requestId: id(10),
  content: { kind: "TEXT", text: "  Hello 中文\n🌏 " },
};
export const ack = { status: "committed", conversationId: chat, messageId: id(11), seq: 1, createdAt: time };

export async function database(t) {
  const db = new DatabaseSync(":memory:");
  t.after(() => db.close());
  const repo = new Repository({
    async query(sql, binds) {
      const statement = db.prepare(sql);
      statement.setReadBigInts(true);
      return statement
        .all(...binds)
        .map((row) => Object.values(row).map((v) => (v === null ? null : String(v))));
    },
    async transaction(statements) {
      db.exec("BEGIN");
      try {
        for (const [sql, binds, expected] of statements) {
          const { changes } = db.prepare(sql).run(...binds);
          if (expected !== null) assert.equal(changes, expected);
        }
        db.exec("COMMIT");
      } catch (error) {
        db.exec("ROLLBACK");
        throw new SendStorageFailure(error);
      }
    },
  });
  await repo.initialize();
  return repo;
}
