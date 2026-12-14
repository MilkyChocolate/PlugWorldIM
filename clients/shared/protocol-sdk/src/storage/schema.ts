import type { Statement } from "./models.js";

// v1 is the retained old-schema fixture; v2 adds user materialization/cursor.
// Fresh creation and forward migration both run in a single native transaction.
export const v1: Statement[] = [
  [
    `CREATE TABLE messages (
    local_id INTEGER PRIMARY KEY,
    conversation_id TEXT NOT NULL,
    request_id TEXT,
    sender_id TEXT NOT NULL,
    content TEXT NOT NULL,
    state TEXT NOT NULL CHECK(state IN ('SENDING','SENT','FAILED')),
    server_message_id TEXT,
    server_seq INTEGER CHECK(server_seq IS NULL OR server_seq > 0),
    server_time TEXT,
    CHECK((state='SENT') = (server_message_id IS NOT NULL)),
    CHECK((server_message_id IS NULL) = (server_seq IS NULL)),
    CHECK((server_message_id IS NULL) = (server_time IS NULL)),
    UNIQUE(conversation_id,request_id),
    UNIQUE(server_message_id),
    UNIQUE(conversation_id,server_seq)
  )`,
    [],
    null,
  ],
  [
    "CREATE TABLE conversations (conversation_id TEXT PRIMARY KEY, contiguous_seq INTEGER NOT NULL DEFAULT 0 CHECK(contiguous_seq>=0))",
    [],
    null,
  ],
  ["PRAGMA user_version=1", [], null],
];
export const v2: Statement[] = [
  [
    "CREATE TABLE user_state (kind TEXT NOT NULL, subject_id TEXT NOT NULL, revision INTEGER NOT NULL, PRIMARY KEY(kind,subject_id))",
    [],
    null,
  ],
  [
    "CREATE TABLE user_cursor (singleton INTEGER PRIMARY KEY CHECK(singleton=1), cursor TEXT NOT NULL)",
    [],
    null,
  ],
  ["INSERT INTO user_cursor VALUES(1,'0')", [], 1],
  ["PRAGMA user_version=2", [], null],
];
// Every database belongs to one account. A marker prevents a snapshot from a
// different session owner replacing the existing full list by mistake.
export const v3: Statement[] = [
  [
    `CREATE TABLE snapshots (
    kind TEXT PRIMARY KEY,
    actor TEXT NOT NULL,
    payload TEXT NOT NULL
  )`,
    [],
    null,
  ],
  [
    `CREATE TABLE user_events (
    event_id TEXT PRIMARY KEY,
    cursor TEXT UNIQUE NOT NULL,
    kind TEXT NOT NULL,
    subject_id TEXT NOT NULL,
    revision INTEGER NOT NULL
  )`,
    [],
    null,
  ],
  ["PRAGMA user_version=3", [], null],
];
// v3 rejected membership events before committing. The other event kinds
// retain their original keys, revisions, cursors and full cached snapshots.
export const v4: Statement[] = [
  [
    `CREATE TABLE membership_state (
    conversation_id TEXT NOT NULL,
    user_id TEXT NOT NULL,
    revision INTEGER NOT NULL,
    PRIMARY KEY(conversation_id,user_id)
  )`,
    [],
    null,
  ],
  ["ALTER TABLE user_events ADD COLUMN user_id TEXT", [], null],
  ["ALTER TABLE snapshots ADD COLUMN version INTEGER NOT NULL DEFAULT 0", [], null],
  ["PRAGMA user_version=4", [], null],
];
