import type { Friend } from "../friend/wire.js";
import type { MemberRow } from "../group/wire.js";

export interface UserSnapshots {
  actor: string;
  friends?: Friend[];
  members?: MemberRow[];
  /** Local versions captured independently before reading each full snapshot. */
  friendVersion?: string;
  memberVersion?: string;
}

// Safe numeric inputs remain convenient; larger SQLite integers use exact bigint.
export type Sequence = number | bigint;
export type State = "SENDING" | "SENT" | "FAILED";
export interface LocalMessage {
  conversationId: string;
  requestId: string;
  senderId: string;
  content: { kind: "TEXT"; text: string };
}
export interface ServerMessage extends LocalMessage {
  messageId: string;
  seq: Sequence;
  createdAt: string;
}
export interface RealtimeMessage extends Omit<ServerMessage, "requestId"> {}
export interface Committed {
  status: "committed";
  conversationId: string;
  messageId: string;
  seq: Sequence;
  createdAt: string;
}
export type UserEvent = {
  eventId: string;
  cursor: string;
  subjectId: string;
  revision: Sequence;
} & ({ kind: "friend.changed" | "conversation.changed" } | { kind: "membership.changed"; userId: string });
export interface UserPage {
  syncVersion: "1.0";
  type: "sync.user.page";
  requestId: string;
  events: UserEvent[];
  nextCursor: string;
  hasMore: boolean;
}
export type Bind = string | null;
// All steps go through ONE native transaction. expectedChanges is a generic
// row-count assertion; a mismatch rolls back the entire intent.
export type Statement = [sql: string, binds: Bind[], expectedChanges: number | null];
export interface Database {
  transaction(statements: Statement[]): Promise<void>;
  query(sql: string, binds: Bind[]): Promise<(string | null)[][]>;
}
