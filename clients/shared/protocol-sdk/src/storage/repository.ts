import type {
  Bind,
  Committed,
  Database,
  LocalMessage,
  RealtimeMessage,
  ServerMessage,
  Sequence,
  Statement,
  UserEvent,
  UserPage,
  UserSnapshots,
} from "./models.js";
import { v1, v2, v3, v4 } from "./schema.js";
import { friendList, type Friend } from "../friend/wire.js";
import type { MemberRow } from "../group/wire.js";
import { uuid, WireFailure } from "../send/wire.js";
import { memberList, validatedSnapshots } from "./snapshots.js";

function text(m: LocalMessage | RealtimeMessage): string {
  if (m.content.kind !== "TEXT" || !m.content.text || [...m.content.text].length > 4096)
    throw new Error("Invalid text");
  return m.content.text;
}
function seq(n: Sequence): string {
  // Numbers outside the safe range may already have rounded before this call.
  if (typeof n === "number" && !Number.isSafeInteger(n)) throw new Error("Use bigint for exact sequence");
  const value = BigInt(n);
  if (value < 1n || value > 9223372036854775807n) throw new Error("Sequence outside SQLite integer storage");
  return value.toString();
}
const step = (sql: string, binds: Bind[] = [], expected: number | null = null): Statement => [
  sql,
  binds,
  expected,
];
// An assertion is an UPDATE with a predicate over the SAME transaction snapshot.
// Every account has exactly one cursor row; no schema-level business trigger.
const assert = (condition: string, binds: Bind[]): Statement =>
  step("UPDATE user_cursor SET cursor=cursor WHERE singleton=1 AND (" + condition + ")", binds, 1);
type SnapshotKind = "friend.changed" | "conversation.changed";
const snapshotVersionSql = "COALESCE((SELECT CAST(version AS TEXT) FROM snapshots WHERE kind=?),'-1')";
const expectVersion = (kind: SnapshotKind, version: string): Statement =>
  assert(snapshotVersionSql + "=?", [kind, version]);

// Compare each affected member independently. A high revision for one user
// must not suppress a different user's first event in the same conversation.
function storeSnapshot(
  kind: SnapshotKind,
  actor: string,
  rows: Friend[] | MemberRow[],
  events?: UserEvent[],
): Statement {
  const binds: Bind[] = [kind, actor, JSON.stringify(rows)];
  const conditions = events?.map((event) => {
    if (event.kind === "membership.changed") {
      binds.push(event.subjectId, event.userId, seq(event.revision));
      return "NOT EXISTS(SELECT 1 FROM membership_state WHERE conversation_id=? AND user_id=? AND revision>=?)";
    }
    binds.push(event.kind, event.subjectId, seq(event.revision));
    return "NOT EXISTS(SELECT 1 FROM user_state WHERE kind=? AND subject_id=? AND revision>=?)";
  });
  return step(
    `INSERT INTO snapshots(kind,actor,payload)
    SELECT ?,?,? WHERE ${conditions ? conditions.join(" OR ") : "1"}
    ON CONFLICT(kind) DO UPDATE SET payload=excluded.payload, version=snapshots.version+1`,
    binds,
  );
}

function advance(conversationId: string): Statement[] {
  // A pushed message lacks the sender's original requestId. While that sender
  // has an unresolved local intent, leave it in the next history range so that
  // a lost ACK can be recovered without guessing identity from the text.
  return [
    step("INSERT INTO conversations(conversation_id) VALUES(?) ON CONFLICT DO NOTHING", [conversationId]),
    step(
      `WITH RECURSIVE prefix(n) AS (
      SELECT contiguous_seq FROM conversations WHERE conversation_id=?
      UNION ALL SELECT n+1 FROM prefix WHERE n<9223372036854775807 AND EXISTS(
        SELECT 1 FROM messages m WHERE conversation_id=? AND server_seq=n+1
        AND (m.request_id IS NOT NULL OR NOT EXISTS (
          SELECT 1 FROM messages pending WHERE pending.conversation_id=m.conversation_id
          AND pending.sender_id=m.sender_id AND pending.state<>'SENT')))
    ) UPDATE conversations SET contiguous_seq=(SELECT MAX(n) FROM prefix) WHERE conversation_id=?`,
      [conversationId, conversationId, conversationId],
      1,
    ),
  ];
}
export class Repository {
  constructor(readonly db: Database) {}
  async initialize(): Promise<void> {
    const version = Number((await this.db.query("PRAGMA user_version", []))[0][0]);
    if (![0, 1, 2, 3, 4].includes(version)) throw new Error("Unsupported local schema version");
    if (version === 4) return;
    await this.db.transaction([
      ...(version === 0 ? v1 : []),
      ...(version < 2 ? v2 : []),
      ...(version < 3 ? v3 : []),
      ...v4,
    ]);
  }
  // Run once when taking ownership of an account database, before starting a
  // sender. An interrupted attempt may be retried with the same ID and text.
  async recoverPending(): Promise<void> {
    await this.db.transaction([step("UPDATE messages SET state='FAILED' WHERE state='SENDING'")]);
  }
  async localSend(m: LocalMessage): Promise<void> {
    await this.db.transaction([
      step(
        `INSERT INTO messages(conversation_id,request_id,sender_id,content,state)
      VALUES(?,?,?,?,'SENDING') ON CONFLICT(conversation_id,request_id) DO UPDATE SET
      state=CASE WHEN messages.state='SENT' THEN 'SENT' ELSE 'SENDING' END
      WHERE messages.sender_id=excluded.sender_id AND messages.content=excluded.content`,
        [m.conversationId, m.requestId, m.senderId, text(m)],
        1,
      ),
    ]);
  }
  async markFailed(conversationId: string, requestId: string): Promise<void> {
    await this.db.transaction([
      step(
        `UPDATE messages SET state=CASE WHEN state='SENT' THEN 'SENT' ELSE 'FAILED' END
      WHERE conversation_id=? AND request_id=?`,
        [conversationId, requestId],
        1,
      ),
    ]);
  }
  private materialize(m: ServerMessage | RealtimeMessage, requestId: string | null): Statement[] {
    const values: Bind[] = [
      m.conversationId,
      requestId,
      m.senderId,
      text(m),
      m.messageId,
      seq(m.seq),
      m.createdAt,
    ];
    // Check every durable identity/content before an unknown realtime row can
    // be merged. No INSERT OR REPLACE may erase a conflicting committed row.
    const guards: Statement[] = [
      assert(
        `NOT EXISTS(SELECT 1 FROM messages WHERE
        ((conversation_id=? AND request_id=?) OR server_message_id=? OR (conversation_id=? AND server_seq=?))
        AND (conversation_id<>? OR sender_id<>? OR content<>? OR
          (request_id IS NOT NULL AND ? IS NOT NULL AND request_id<>?) OR
          (server_message_id IS NOT NULL AND server_message_id<>?) OR
          (server_seq IS NOT NULL AND server_seq<>?) OR
          (server_time IS NOT NULL AND server_time<>?)))`,
        [
          m.conversationId,
          requestId,
          m.messageId,
          m.conversationId,
          seq(m.seq),
          m.conversationId,
          m.senderId,
          text(m),
          requestId,
          requestId,
          m.messageId,
          seq(m.seq),
          m.createdAt,
        ],
      ),
    ];
    if (requestId !== null) {
      guards.push(
        step(
          "DELETE FROM messages WHERE server_message_id=? AND request_id IS NULL AND EXISTS(SELECT 1 FROM messages WHERE conversation_id=? AND request_id=?)",
          [m.messageId, m.conversationId, requestId],
        ),
      );
      // If no local row exists, first attach the request to an existing realtime row.
      guards.push(
        step("UPDATE messages SET request_id=? WHERE server_message_id=? AND request_id IS NULL", [
          requestId,
          m.messageId,
        ]),
      );
    }
    guards.push(
      step(
        `INSERT INTO messages(conversation_id,request_id,sender_id,content,state,server_message_id,server_seq,server_time)
      VALUES(?,?,?,?,'SENT',?,?,?)
      ON CONFLICT DO UPDATE SET
        state='SENT', server_message_id=excluded.server_message_id,
        server_seq=excluded.server_seq, server_time=excluded.server_time,
        request_id=COALESCE(messages.request_id,excluded.request_id)`,
        values,
        1,
      ),
    );
    return guards;
  }
  async syncMessages(messages: ServerMessage[], failBeforeAdvance = false): Promise<void> {
    const statements = messages.flatMap((m) => this.materialize(m, m.requestId));
    if (failBeforeAdvance) statements.push(step("INSERT INTO __fault_injection_missing_table VALUES(1)"));
    for (const id of new Set(messages.map((m) => m.conversationId))) statements.push(...advance(id));
    await this.db.transaction(statements);
  }
  async realtime(m: RealtimeMessage, failBeforeAdvance = false): Promise<void> {
    const statements = this.materialize(m, null);
    if (failBeforeAdvance) statements.push(step("INSERT INTO __fault_injection_missing_table VALUES(1)"));
    await this.db.transaction([...statements, ...advance(m.conversationId)]);
  }
  async committedAck(requestId: string, ack: Committed): Promise<void> {
    if (ack.status !== "committed") throw new Error("Only durable committed ACK accepted");
    const c = ack.conversationId,
      id = ack.messageId,
      n = seq(ack.seq),
      time = ack.createdAt;
    await this.db.transaction([
      assert("EXISTS(SELECT 1 FROM messages WHERE conversation_id=? AND request_id=?)", [c, requestId]),
      assert(
        `NOT EXISTS(SELECT 1 FROM messages s JOIN messages l ON l.conversation_id=? AND l.request_id=?
        WHERE (s.server_message_id=? OR (s.conversation_id=? AND s.server_seq=?) OR s.local_id=l.local_id)
        AND (s.conversation_id<>? OR s.sender_id<>l.sender_id OR s.content<>l.content OR
          (s.request_id IS NOT NULL AND s.request_id<>?) OR
          (s.server_message_id IS NOT NULL AND s.server_message_id<>?) OR
          (s.server_seq IS NOT NULL AND s.server_seq<>?) OR
          (s.server_time IS NOT NULL AND s.server_time<>?)))`,
        [c, requestId, id, c, n, c, requestId, id, n, time],
      ),
      step("DELETE FROM messages WHERE server_message_id=? AND request_id IS NULL", [id]),
      step(
        "UPDATE messages SET state='SENT',server_message_id=?,server_seq=?,server_time=? WHERE conversation_id=? AND request_id=?",
        [id, n, time, c, requestId],
        1,
      ),
      ...advance(c),
    ]);
  }
  async userPage(
    page: UserPage,
    expectedCursor: string,
    failBeforeAdvance = false,
    snapshots?: UserSnapshots,
  ): Promise<void> {
    if (
      page.syncVersion !== "1.0" ||
      page.type !== "sync.user.page" ||
      !page.nextCursor ||
      [...page.nextCursor].length > 256 ||
      page.events.length > 100 ||
      typeof page.hasMore !== "boolean" ||
      (page.events.length
        ? page.events.at(-1)!.cursor !== page.nextCursor
        : page.nextCursor !== expectedCursor || page.hasMore)
    )
      throw new WireFailure();
    uuid(page.requestId);
    const statements: Statement[] = [assert("cursor=?", [expectedCursor])];
    if (page.events.length) {
      const { actor, friends, friendVersion, members, memberVersion } = validatedSnapshots(page, snapshots);
      statements.push(assert("NOT EXISTS(SELECT 1 FROM snapshots WHERE actor<>?)", [actor]));
      if (friends) {
        if (friendVersion !== undefined) statements.push(expectVersion("friend.changed", friendVersion));
        statements.push(
          storeSnapshot(
            "friend.changed",
            actor,
            friends,
            page.events.filter((e) => e.kind === "friend.changed"),
          ),
        );
      }
      if (members) {
        if (memberVersion !== undefined)
          statements.push(expectVersion("conversation.changed", memberVersion));
        statements.push(
          storeSnapshot(
            "conversation.changed",
            actor,
            members,
            page.events.filter((e) => e.kind !== "friend.changed"),
          ),
        );
      }
    }
    const cursors = new Set([expectedCursor]);
    const ids = new Set<string>();
    for (const event of page.events) {
      const eventId = uuid(event.eventId);
      if (
        uuid(event.subjectId) !== event.subjectId ||
        !event.cursor ||
        [...event.cursor].length > 256 ||
        event.cursor === "0" ||
        cursors.has(event.cursor) ||
        ids.has(eventId)
      )
        throw new WireFailure();
      cursors.add(event.cursor);
      ids.add(eventId);
      const revision = seq(event.revision);
      // A previously committed event/cursor must never move progress backwards.
      statements.push(
        step(
          "INSERT INTO user_events(event_id,cursor,kind,subject_id,revision,user_id) VALUES(?,?,?,?,?,?)",
          [
            eventId,
            event.cursor,
            event.kind,
            event.subjectId,
            revision,
            event.kind === "membership.changed" ? event.userId : null,
          ],
          1,
        ),
      );
      statements.push(
        event.kind === "membership.changed"
          ? step(
              `INSERT INTO membership_state(conversation_id,user_id,revision) VALUES(?,?,?)
            ON CONFLICT(conversation_id,user_id) DO UPDATE SET revision=MAX(membership_state.revision,excluded.revision)`,
              [event.subjectId, event.userId, revision],
              1,
            )
          : step(
              `INSERT INTO user_state VALUES(?,?,?) ON CONFLICT(kind,subject_id)
        DO UPDATE SET revision=MAX(user_state.revision,excluded.revision)`,
              [event.kind, event.subjectId, revision],
              1,
            ),
      );
    }
    if (failBeforeAdvance) statements.push(step("INSERT INTO __fault_injection_missing_table VALUES(1)"));
    statements.push(
      step(
        "UPDATE user_cursor SET cursor=? WHERE singleton=1 AND cursor=?",
        [page.nextCursor, expectedCursor],
        1,
      ),
    );
    await this.db.transaction(statements);
  }
  private async snapshot<T>(
    kind: SnapshotKind,
    validate: (data: unknown, actor: string) => T[],
  ): Promise<T[]> {
    const rows = await this.db.query("SELECT actor,payload FROM snapshots WHERE kind=?", [kind]);
    if (!rows.length) return [];
    const [actor, payload] = rows[0];
    if (!payload) throw new WireFailure();
    return validate(JSON.parse(payload), uuid(actor));
  }
  async friends(): Promise<Friend[]> {
    return this.snapshot("friend.changed", (friends, actor) => friendList({ friends }, actor));
  }
  async members(): Promise<MemberRow[]> {
    return this.snapshot("conversation.changed", memberList);
  }
  private async snapshotVersion(kind: SnapshotKind): Promise<string> {
    const [[value]] = await this.db.query("SELECT " + snapshotVersionSql, [kind]);
    if (!value || !/^(?:-1|0|[1-9]\d*)$/.test(value)) throw new WireFailure();
    return value;
  }
  friendsVersion(): Promise<string> {
    return this.snapshotVersion("friend.changed");
  }
  membersVersion(): Promise<string> {
    return this.snapshotVersion("conversation.changed");
  }
  // Standalone full refreshes do not acknowledge any user events. Compare
  // against the version observed before starting the scan when reads overlap.
  async replaceFriends(actor: string, friends: Friend[], expectedVersion: string): Promise<void> {
    const owner = uuid(actor);
    await this.db.transaction([
      assert("NOT EXISTS(SELECT 1 FROM snapshots WHERE actor<>?)", [owner]),
      expectVersion("friend.changed", expectedVersion),
      storeSnapshot("friend.changed", owner, friendList({ friends }, owner)),
    ]);
  }
  async replaceMembers(actor: string, members: MemberRow[], expectedVersion?: string): Promise<void> {
    const owner = uuid(actor);
    const statements = [assert("NOT EXISTS(SELECT 1 FROM snapshots WHERE actor<>?)", [owner])];
    if (expectedVersion !== undefined)
      statements.push(expectVersion("conversation.changed", expectedVersion));
    statements.push(storeSnapshot("conversation.changed", owner, memberList(members, owner)));
    await this.db.transaction(statements);
  }
  async messages(conversationId: string): Promise<(string | null)[][]> {
    return this.db.query(
      `SELECT request_id,sender_id,content,state,server_message_id,CAST(server_seq AS TEXT),server_time
      FROM messages WHERE conversation_id=? ORDER BY server_seq IS NULL,server_seq,local_id`,
      [conversationId],
    );
  }
  async contiguous(conversationId: string): Promise<bigint> {
    const rows = await this.db.query(
      "SELECT CAST(contiguous_seq AS TEXT) FROM conversations WHERE conversation_id=?",
      [conversationId],
    );
    if (rows.length === 0) return 0n;
    const value = rows[0][0];
    if (typeof value !== "string" || !/^(0|[1-9][0-9]*)$/.test(value))
      throw new Error("Invalid contiguous sequence");
    const sequence = BigInt(value);
    if (sequence > 9223372036854775807n) throw new Error("Invalid contiguous sequence");
    return sequence;
  }
  async conversationIds(): Promise<string[]> {
    return (
      await this.db.query(
        "SELECT conversation_id FROM conversations UNION SELECT conversation_id FROM messages UNION SELECT subject_id FROM user_state WHERE kind='conversation.changed' UNION SELECT conversation_id FROM membership_state ORDER BY 1",
        [],
      )
    ).map((r) => r[0]!);
  }
  async cursor(): Promise<string> {
    return (await this.db.query("SELECT cursor FROM user_cursor WHERE singleton=1", []))[0][0]!;
  }
}
