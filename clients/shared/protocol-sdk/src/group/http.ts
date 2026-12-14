import { isTransport, MAX_RESPONSE, origin, readJson } from "../http.js";
import { parse, object, WireFailure } from "../send/wire.js";
import { memberList } from "../storage/snapshots.js";
import { id, targets, result, page, start, type Continuation, type MemberRow } from "./wire.js";

export class GroupFailure extends Error {
  constructor(
    readonly kind: "transport" | "protocol" | "rejected" | "authentication",
    readonly code = "",
    options?: ErrorOptions,
  ) {
    super("Group " + kind, options);
  }
}

const codes: Record<number, string[]> = {
  400: ["VALIDATION_FAILED"],
  401: [
    "AUTH_REQUIRED",
    "AUTH_TOKEN_INVALID",
    "AUTH_TOKEN_EXPIRED",
    "AUTH_SESSION_REVOKED",
    "AUTH_SESSION_EPOCH_STALE",
    "AUTH_CLIENT_TYPE_MISMATCH",
  ],
  403: ["AUTHORIZATION_DENIED"],
  409: ["GROUP_REQUEST_CONFLICT"],
  500: ["INTERNAL_SERVER_ERROR"],
};

function rejection(status: number, value: unknown, requestId: string, mutation: boolean): never {
  if (!mutation && ![400, 401, 500].includes(status)) throw new WireFailure();
  const p = object(value, ["error", "requestId"]);
  const { code, message } = object(p.error, ["code", "message"]);
  if (typeof code !== "string" || !codes[status]?.includes(code) || typeof message !== "string")
    throw new WireFailure();

  // The adapter may generate a tracking ID before it has parsed the request.
  // An uncorrelated response never confirms or discards a pending write.
  if (id(p.requestId) !== requestId) throw new GroupFailure("protocol", code);
  if (status === 500) throw new GroupFailure("transport", code);
  throw new GroupFailure(status === 401 ? "authentication" : "rejected", code);
}

export class GroupHttp {
  private readonly base: string;
  constructor(
    endpoint: string,
    private readonly actor: string,
    private readonly token: string,
    private readonly fetcher: typeof fetch = fetch,
    private readonly transport: (error: unknown) => boolean = isTransport,
  ) {
    this.actor = id(actor);
    this.base = origin(endpoint, token);
  }

  private async request<T>(
    path: string,
    expected: number,
    requestId: string,
    signal: AbortSignal,
    decode: (value: unknown) => T,
    body?: string,
  ): Promise<T> {
    if (signal.aborted) throw new GroupFailure("transport");
    try {
      const response = await this.fetcher(this.base + path, {
        method: body === undefined ? "GET" : "POST",
        body,
        headers: { "Content-Type": "application/json", Authorization: "Bearer " + this.token },
        signal,
        credentials: "omit",
        redirect: "error",
        cache: "no-store",
      });
      if (response.status > 500) throw new GroupFailure("transport");
      const value = parse(await readJson(response), MAX_RESPONSE);
      if (signal.aborted) throw new GroupFailure("transport");
      if (response.status !== expected) rejection(response.status, value, requestId, body !== undefined);
      return decode(value);
    } catch (error) {
      if (error instanceof WireFailure) throw new GroupFailure("protocol");
      if (this.transport(error) || isTransport(error))
        throw new GroupFailure("transport", "", { cause: error });
      throw error;
    }
  }

  async mutate(requestId: string, selected: readonly string[], signal: AbortSignal, conversation?: string) {
    requestId = id(requestId);
    const memberUserIds = targets(selected, this.actor);
    const adding = conversation !== undefined;
    const path = adding ? "/v1/groups/" + id(conversation) + "/members" : "/v1/groups";
    return this.request(
      path,
      adding ? 200 : 201,
      requestId,
      signal,
      (value) => result(value, requestId, this.actor, memberUserIds, conversation),
      JSON.stringify({ requestId, memberUserIds }),
    );
  }

  async members(requestId: string, signal: AbortSignal, after: Continuation = start) {
    requestId = id(requestId);
    const q = new URLSearchParams({ requestId, limit: "100" });
    if (after.afterConversationId || after.afterMemberUserId) {
      q.set("afterConversationId", id(after.afterConversationId));
      q.set("afterMemberUserId", id(after.afterMemberUserId));
    }
    return this.request("/v1/conversations?" + q, 200, requestId, signal, (value) =>
      page(value, requestId, after),
    );
  }

  // Each page reflects current authorization, not a frozen server snapshot.
  // Retry one vanished boundary from scratch, and surface repeated invalidation.
  async allMembers(signal: AbortSignal): Promise<MemberRow[]> {
    let after: Continuation = start;
    let restarted = false;
    const rows: MemberRow[] = [];
    for (;;) {
      try {
        const current = await this.members(crypto.randomUUID(), signal, after);
        rows.push(...current.items);
        if (!current.hasMore) return memberList(rows, this.actor);
        after = current.next;
      } catch (error) {
        if (error instanceof WireFailure) throw new GroupFailure("protocol");
        if (
          restarted ||
          !after.afterConversationId ||
          !(error instanceof GroupFailure) ||
          error.kind !== "rejected" ||
          error.code !== "VALIDATION_FAILED"
        )
          throw error;
        restarted = true;
        rows.length = 0;
        after = start;
      }
    }
  }
}
