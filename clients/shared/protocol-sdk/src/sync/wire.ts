import { WireFailure, parse, object, uuid, positive, timestamp, content } from "../send/wire.js";
import type { UserPage, UserEvent, ServerMessage } from "../storage/models.js";
import { MAX_RESPONSE } from "../http.js";
export { MAX_RESPONSE };
export interface ConversationPage {
  messages: ServerMessage[];
  hasMore: boolean;
}
const invalid = (): never => {
  throw new SyncFailure("protocol", "Invalid Sync response");
};
export function cursor(v: unknown): string {
  if (typeof v !== "string" || [...v].length < 1 || [...v].length > 256) return invalid();
  return v;
}
function list(v: unknown): unknown[] {
  if (!Array.isArray(v) || v.length > 100) return invalid();
  return v;
}
function base(raw: string, keys: string[], requestId: string, type: string) {
  const p = object(parse(raw, MAX_RESPONSE), keys);
  if (
    p.syncVersion !== "1.0" ||
    p.type !== type ||
    uuid(p.requestId) !== requestId ||
    typeof p.hasMore !== "boolean"
  )
    return invalid();
  return p;
}
export function userPage(raw: string, requestId: string, inputCursor: string): UserPage {
  try {
    cursor(inputCursor);
    const p = base(
      raw,
      ["syncVersion", "type", "requestId", "events", "nextCursor", "hasMore"],
      requestId,
      "sync.user.page",
    );
    const ids = new Set<string>(),
      cursors = new Set<string>();
    const events = list(p.events).map((v): UserEvent => {
      const keys = ["eventId", "cursor", "kind", "subjectId", "revision"];
      if ((v as { kind?: unknown })?.kind === "membership.changed") keys.push("userId");
      const e = object(v, keys);
      const eventId = uuid(e.eventId),
        token = cursor(e.cursor);
      if (
        ids.has(eventId) ||
        cursors.has(token) ||
        token === "0" ||
        token === inputCursor ||
        (e.kind !== "friend.changed" && e.kind !== "conversation.changed" && e.kind !== "membership.changed")
      )
        return invalid();
      ids.add(eventId);
      cursors.add(token);
      const event = {
        eventId,
        cursor: token,
        subjectId: uuid(e.subjectId),
        revision: positive(e.revision),
      };
      return e.kind === "membership.changed"
        ? { ...event, kind: e.kind, userId: uuid(e.userId) }
        : { ...event, kind: e.kind };
    });
    const nextCursor = cursor(p.nextCursor),
      hasMore = p.hasMore as boolean;
    if (
      events.length
        ? nextCursor !== events.at(-1)!.cursor || nextCursor === inputCursor
        : nextCursor !== inputCursor || hasMore
    )
      return invalid();
    return { syncVersion: "1.0", type: "sync.user.page", requestId, events, nextCursor, hasMore };
  } catch (error) {
    if (error instanceof WireFailure) return invalid();
    throw error;
  }
}
export function conversationPage(
  raw: string,
  requestId: string,
  conversationId: string,
  afterSeq: bigint,
): ConversationPage {
  try {
    const p = base(
      raw,
      ["syncVersion", "type", "requestId", "conversationId", "messages", "hasMore"],
      requestId,
      "sync.conversation.page",
    );
    if (uuid(p.conversationId) !== conversationId || typeof afterSeq !== "bigint" || afterSeq < 0n)
      return invalid();
    let next = afterSeq + 1n;
    const ids = new Set<string>(),
      requests = new Set<string>();
    const messages = list(p.messages).map((v) => {
      const m = object(v, [
        "conversationId",
        "seq",
        "messageId",
        "senderId",
        "requestId",
        "createdAt",
        "content",
      ]);
      const messageId = uuid(m.messageId),
        rid = uuid(m.requestId),
        seq = positive(m.seq);
      if (
        uuid(m.conversationId) !== conversationId ||
        seq !== next++ ||
        ids.has(messageId) ||
        requests.has(rid)
      )
        return invalid();
      ids.add(messageId);
      requests.add(rid);
      return {
        conversationId,
        seq,
        messageId,
        senderId: uuid(m.senderId),
        requestId: rid,
        createdAt: timestamp(m.createdAt),
        content: content(m.content),
      };
    });
    if (p.hasMore && (!messages.length || next > 9223372036854775807n)) return invalid();
    return { messages, hasMore: p.hasMore as boolean };
  } catch (error) {
    if (error instanceof WireFailure) return invalid();
    throw error;
  }
}
export class SyncFailure extends Error {
  constructor(
    readonly kind: "authentication" | "unavailable" | "protocol" | "transport" | "storage",
    message = "Sync " + kind + " failure",
    readonly code = "",
  ) {
    super(message);
  }
}
export function errorResponse(
  raw: string,
  requestId: string,
  status: number,
  conversation: boolean,
): SyncFailure {
  try {
    const p = object(parse(raw, MAX_RESPONSE), ["requestId", "error"]);
    if (uuid(p.requestId) !== requestId) return invalid();
    const e = p.error as Record<string, unknown>;
    if (
      !e ||
      typeof e !== "object" ||
      Array.isArray(e) ||
      Object.keys(e).some((k) => !["code", "message", "violations"].includes(k)) ||
      typeof e.message !== "string" ||
      !e.message
    )
      return invalid();
    if (e.violations !== undefined) {
      if (!Array.isArray(e.violations)) return invalid();
      for (const v of e.violations) {
        const f = object(v, ["field", "reason"]);
        if (typeof f.field !== "string" || !f.field || typeof f.reason !== "string" || !f.reason)
          return invalid();
      }
    }
    if (typeof e.code !== "string") return invalid();
    if (
      status === 401 &&
      [
        "AUTH_REQUIRED",
        "AUTH_TOKEN_INVALID",
        "AUTH_TOKEN_EXPIRED",
        "AUTH_SESSION_REVOKED",
        "AUTH_SESSION_EPOCH_STALE",
        "AUTH_CLIENT_TYPE_MISMATCH",
      ].includes(e.code)
    )
      return new SyncFailure("authentication", undefined, e.code);
    if (conversation && status === 403 && e.code === "AUTHORIZATION_DENIED")
      return new SyncFailure("unavailable");
    if (
      (status === 400 && e.code === "VALIDATION_FAILED") ||
      (status === 426 && e.code === "PROTOCOL_VERSION_UNSUPPORTED")
    )
      return new SyncFailure("protocol");
    return invalid();
  } catch (error) {
    if (error instanceof WireFailure || error instanceof SyncFailure) return new SyncFailure("protocol");
    throw error;
  }
}
export function userRequest(requestId: string, inputCursor: string): string {
  return JSON.stringify({
    syncVersion: "1.0",
    type: "sync.user.request",
    requestId: uuid(requestId),
    cursor: cursor(inputCursor),
    limit: 100,
  });
}
export function conversationRequest(requestId: string, c: string, afterSeq: bigint): string {
  if (typeof afterSeq !== "bigint" || afterSeq < 0n) return invalid();
  const header = JSON.stringify({
    syncVersion: "1.0",
    type: "sync.conversation.request",
    requestId: uuid(requestId),
    conversationId: uuid(c),
    limit: 100,
  });
  // Keep the integer token exact on runtimes without JSON.rawJSON.
  return header.slice(0, -1) + ',"afterSeq":' + afterSeq.toString() + "}";
}
