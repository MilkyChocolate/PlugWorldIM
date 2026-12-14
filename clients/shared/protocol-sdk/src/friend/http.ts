import { isTransport, MAX_RESPONSE, origin, readJson } from "../http.js";
import { object, parse, uuid, WireFailure } from "../send/wire.js";
import { addFriendResult, friendList, type AddFriendResult, type Friend } from "./wire.js";

export class FriendFailure extends Error {
  constructor(
    readonly kind: "transport" | "protocol" | "rejected" | "authentication",
    readonly code = "",
    options?: ErrorOptions,
  ) {
    super("Friend " + kind, options);
  }
}

// contracts/http/friends.openapi.json defines a server-generated requestId for errors only.
function reject(value: unknown, status: number, adding: boolean): never {
  const result = object(value, ["requestId", "error"]);
  uuid(result.requestId);
  const { code, message } = object(result.error, ["code", "message"]);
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
    404: ["USER_NOT_FOUND"],
    409: ["FRIENDSHIP_STATE_CONFLICT"],
    422: ["FRIEND_SELF_NOT_ALLOWED"],
  };
  if (
    (!adding && status !== 400 && status !== 401) ||
    typeof code !== "string" ||
    !codes[status]?.includes(code) ||
    typeof message !== "string"
  )
    throw new WireFailure();
  throw new FriendFailure(status === 401 ? "authentication" : "rejected", code);
}

export class FriendHttp {
  private readonly base: string;

  constructor(
    endpoint: string,
    private readonly actor: string,
    private readonly token: string,
    private readonly fetcher: typeof fetch = fetch,
    private readonly transport: (error: unknown) => boolean = isTransport,
  ) {
    uuid(actor);
    this.base = origin(endpoint, token);
  }

  private async request<T>(
    target: string | undefined,
    signal: AbortSignal,
    decode: (data: unknown, status: number) => T,
  ): Promise<T> {
    try {
      const adding = target !== undefined;
      const path = "/v1/friends" + (adding ? "/" + uuid(target) : "");
      const response = await this.fetcher(this.base + path, {
        method: adding ? "PUT" : "GET",
        headers: { Authorization: "Bearer " + this.token },
        signal,
        credentials: "omit",
        redirect: "error",
        cache: "no-store",
      });
      if (response.status >= 500) throw new FriendFailure("transport");
      const data = parse(await readJson(response), MAX_RESPONSE);
      if (response.status !== 200 && !(adding && response.status === 201))
        reject(data, response.status, adding);
      return decode(data, response.status);
    } catch (error) {
      if (error instanceof WireFailure) throw new FriendFailure("protocol");
      if (this.transport(error) || isTransport(error))
        throw new FriendFailure("transport", "", { cause: error });
      throw error;
    }
  }

  list(signal: AbortSignal): Promise<Friend[]> {
    return this.request(undefined, signal, (data) => friendList(data, this.actor));
  }

  add(friendUserId: string, signal: AbortSignal): Promise<AddFriendResult> {
    return this.request(friendUserId, signal, (data, status) =>
      addFriendResult(data, this.actor, friendUserId, status),
    );
  }
}
