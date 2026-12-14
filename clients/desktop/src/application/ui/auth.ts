import { WireFailure, object, parse, positive, uuid } from "../../../../shared/protocol-sdk/src/send/wire.js";
import type { Session } from "../send.js";
import { NativeCapabilityFailure, NativeTransportFailure, nativeFetch, secure } from "./native.js";
export interface User {
  userId: string;
  username: string;
  displayName: string;
}
export type { Friend } from "../../../../shared/protocol-sdk/src/friend/wire.js";
import { FriendHttp, FriendFailure } from "../../../../shared/protocol-sdk/src/friend/http.js";
export class ApiFailure extends Error {
  constructor(
    readonly kind: string,
    message: string = kind,
  ) {
    super(message);
  }
}
export const server = "https://localhost:8443";
export function origin(value: string): string {
  if (value !== server) throw new ApiFailure("use_an_https_server_origin", "Use an HTTPS server origin");
  return server;
}
function user(value: unknown): User {
  const o = object(value, ["userId", "username", "displayName"]);
  if (typeof o.username !== "string" || typeof o.displayName !== "string")
    throw new ApiFailure("invalid_server_response", "Invalid server response");
  return { userId: uuid(o.userId), username: o.username, displayName: o.displayName };
}
const metadata = {
  clientType: "DESKTOP",
  deviceId: "plugworldim-desktop",
  clientVersion: "0.1.0",
  protocolVersion: "1",
};
export class Auth {
  session: Session | null = null;
  private slot = "";
  private pending: Promise<Session> | null = null;
  private expires = 0;
  private generation = 0;
  private storage: Promise<void> = Promise.resolve();
  constructor(readonly endpoint: string) {
    origin(endpoint);
  }
  async request(path: string, method = "GET", body?: unknown, authenticated = true): Promise<unknown> {
    const headers: Record<string, string> = { "Content-Type": "application/json" };
    if (authenticated) {
      if (!this.session) throw new ApiFailure("session_expired", "Session expired");
      headers.Authorization = "Bearer " + this.session.accessToken;
    }
    const encoded = body === undefined ? undefined : JSON.stringify(body);
    let response: Response;
    try {
      response = await nativeFetch(this.endpoint + path, {
        method,
        headers,
        ...(body === undefined ? {} : { body: encoded }),
        redirect: "error",
        cache: "no-store",
      });
    } catch (error) {
      if (error instanceof WireFailure)
        throw new ApiFailure("invalid_server_response", "Invalid server response");
      if (error instanceof NativeTransportFailure || error instanceof DOMException)
        throw new ApiFailure("connection_unavailable", "Connection unavailable");
      throw error;
    }
    const expected = path === "/v1/auth/register" ? 201 : path === "/v1/auth/logout" ? 204 : 200;
    if (response.ok && response.status !== expected)
      throw new ApiFailure("invalid_server_response", "Invalid server response");
    if (response.status === 204) return null;
    if (!/^application\/json(?:\s*;|$)/i.test(response.headers.get("content-type") ?? ""))
      throw new ApiFailure("invalid_server_response", "Invalid server response");
    const bytes = await response.arrayBuffer();
    let raw: string;
    try {
      raw = new TextDecoder("utf-8", { fatal: true }).decode(bytes);
    } catch (error) {
      if (error instanceof TypeError)
        throw new ApiFailure("invalid_server_response", "Invalid server response");
      throw error;
    }
    let data: unknown;
    try {
      data = parse(raw, 1048576);
    } catch (error) {
      if (error instanceof WireFailure)
        throw new ApiFailure("invalid_server_response", "Invalid server response");
      throw error;
    }
    if (!response.ok) {
      const code = (data as { error?: { code?: unknown } })?.error?.code;
      if (response.status === 401 && code === "AUTH_TOKEN_EXPIRED") throw new ApiFailure("access_expired");
      throw new ApiFailure(
        response.status === 401 && code === "AUTH_INVALID_CREDENTIALS"
          ? "invalid_credentials"
          : response.status === 401
            ? "session_expired"
            : typeof code === "string"
              ? code
              : "request_failed",
        response.status === 401 && code === "AUTH_INVALID_CREDENTIALS"
          ? "Invalid username or password"
          : response.status === 401
            ? "Session expired"
            : typeof code === "string"
              ? code
              : "Request failed",
      );
    }
    return data;
  }
  private async accept(data: unknown, g: number): Promise<Session> {
    if (g !== this.generation) throw new ApiFailure("session_expired", "Session expired");
    const result = object(data, ["session", "tokens", "replacedExistingSession"]),
      s = object(result.session, ["sessionId", "userId", "clientType", "sessionEpoch", "status"]);
    const t = object(result.tokens, [
      "accessToken",
      "accessTokenExpiresInSeconds",
      "refreshToken",
      "refreshTokenExpiresInSeconds",
      "refreshTokenDelivery",
    ]);
    if (
      s.clientType !== "DESKTOP" ||
      s.status !== "ACTIVE" ||
      t.refreshTokenDelivery !== "RESPONSE_BODY_FOR_OS_SECURE_STORAGE" ||
      typeof t.accessToken !== "string" ||
      !t.accessToken ||
      typeof t.refreshToken !== "string" ||
      !t.refreshToken ||
      typeof result.replacedExistingSession !== "boolean"
    )
      throw new ApiFailure("invalid_server_response", "Invalid server response");
    const next = {
      userId: uuid(s.userId),
      sessionId: uuid(s.sessionId),
      sessionEpoch: positive(s.sessionEpoch),
      accessToken: t.accessToken,
    };
    const slot = this.endpoint + "/" + next.userId + "/" + next.sessionId;
    if (
      (this.slot && this.slot !== slot) ||
      (this.session && this.session.sessionEpoch !== next.sessionEpoch)
    )
      throw new ApiFailure("invalid_server_response", "Invalid server response");
    const refreshToken = t.refreshToken,
      expires = Number(positive(t.accessTokenExpiresInSeconds));
    positive(t.refreshTokenExpiresInSeconds);
    const write = this.storage.then(async () => {
      if (g !== this.generation) throw new ApiFailure("session_expired", "Session expired");
      await secure.write(slot, refreshToken);
      if (g !== this.generation) {
        await secure.remove(slot);
        throw new ApiFailure("session_expired", "Session expired");
      }
      try {
        await secure.write(this.endpoint + "/current", slot);
        this.slot = slot;
      } catch (error) {
        try {
          await secure.remove(slot);
        } catch (cleanup) {
          throw new AggregateError([error, cleanup], "Secure storage cleanup failed");
        }
        throw error;
      }
    });
    this.storage = write.then(
      () => undefined,
      () => undefined,
    );
    try {
      await write;
    } catch (error) {
      this.session = null;
      if (error instanceof NativeCapabilityFailure && error.code === "Secure credential storage unavailable")
        throw new ApiFailure(
          "secure_credential_storage_unavailable",
          "Secure credential storage unavailable",
        );
      throw error;
    }
    if (g !== this.generation) throw new ApiFailure("session_expired", "Session expired");
    this.session = next;
    this.expires = Date.now() + expires * 1000;
    return next;
  }
  async register(username: string, password: string) {
    const result = object(
      await this.request("/v1/auth/register", "POST", { username, password, displayName: username }, false),
      ["user"],
    );
    return user(result.user);
  }
  async login(username: string, password: string) {
    const g = this.generation;
    return this.accept(
      await this.request("/v1/auth/login", "POST", { username, password, ...metadata }, false),
      g,
    );
  }
  async restore(): Promise<Session | null> {
    return (await this.savedAccount()) ? this.refresh() : null;
  }
  async savedAccount(): Promise<string | null> {
    const g = this.generation,
      slot = await secure.read(this.endpoint + "/current");
    if (g !== this.generation) throw new ApiFailure("session_expired", "Session expired");
    if (!slot) return null;
    if (!slot.startsWith(this.endpoint + "/"))
      throw new ApiFailure("secure_credential_metadata_invalid", "Secure credential metadata invalid");
    const parts = slot.slice(this.endpoint.length + 1).split("/");
    if (parts.length !== 2)
      throw new ApiFailure("secure_credential_metadata_invalid", "Secure credential metadata invalid");
    uuid(parts[1]);
    this.slot = slot;
    return uuid(parts[0]);
  }
  refresh(): Promise<Session> {
    return (this.pending ??= this.rotate().finally(() => {
      this.pending = null;
    }));
  }
  private async rotate(): Promise<Session> {
    const g = this.generation;
    const token = await secure.read(this.slot);
    if (g !== this.generation) throw new ApiFailure("session_expired", "Session expired");
    if (!token) {
      await this.clear();
      throw new ApiFailure("session_expired", "Session expired");
    }
    try {
      return await this.accept(
        await this.request("/v1/auth/refresh/native", "POST", { refreshToken: token, ...metadata }, false),
        g,
      );
    } catch (error) {
      if (g === this.generation && error instanceof ApiFailure && error.kind === "session_expired") {
        try {
          await this.clear();
        } catch (cleanup) {
          if (cleanup === error) throw error;
          throw new AggregateError([error, cleanup], "Refresh cleanup failed");
        }
      }
      throw error;
    }
  }
  needsRefresh() {
    return !!this.session && Date.now() > this.expires - 60000;
  }
  async clear() {
    this.generation++;
    this.session = null;
    await this.storage;
    const slot = this.slot;
    this.slot = "";
    if (!slot) return;
    const current = this.endpoint + "/current";
    const pointer = await secure.read(current);
    const cleanups = await Promise.allSettled([
      secure.remove(slot),
      ...(pointer === slot ? [secure.remove(current)] : []),
    ]);
    const errors = cleanups.flatMap((r) => (r.status === "rejected" ? [r.reason] : []));
    if (errors.length) throw new AggregateError(errors, "Secure storage cleanup failed");
  }
  async logout() {
    const remote = this.session ? this.request("/v1/auth/logout", "POST", {}) : Promise.resolve();
    const settled = await Promise.allSettled([this.clear(), remote]);
    const failures = [
      ...new Set(settled.filter((result) => result.status === "rejected").map((result) => result.reason)),
    ];
    if (failures.length === 1) throw failures[0];
    if (failures.length > 1) throw new AggregateError(failures, "Logout failed");
  }
  async profile(): Promise<User> {
    const o = object(await this.request("/v1/users/me"), ["user"]);
    const current = user(o.user);
    if (current.userId !== this.session?.userId)
      throw new ApiFailure("invalid_server_response", "Invalid server response");
    return current;
  }
  async search(query: string): Promise<User[]> {
    const o = object(await this.request("/v1/users/search?username=" + encodeURIComponent(query)), ["users"]);
    if (!Array.isArray(o.users)) throw new ApiFailure("invalid_server_response", "Invalid server response");
    return o.users.map(user);
  }

  private async friendRequest<T>(work: (http: FriendHttp, signal: AbortSignal) => Promise<T>) {
    const session = this.session;
    if (!session) throw new ApiFailure("session_expired", "Session expired");
    const http = new FriendHttp(
      this.endpoint,
      session.userId,
      session.accessToken,
      nativeFetch,
      (error) => error instanceof NativeTransportFailure,
    );
    try {
      return await work(http, new AbortController().signal);
    } catch (error) {
      if (!(error instanceof FriendFailure)) throw error;
      if (error.code === "AUTH_TOKEN_EXPIRED") throw new ApiFailure("access_expired");
      if (error.kind === "authentication") throw new ApiFailure("session_expired", "Session expired");
      if (error.kind === "rejected") throw new ApiFailure(error.code);
      throw new ApiFailure(error.kind === "transport" ? "connection_unavailable" : "invalid_server_response");
    }
  }
  friends() {
    return this.friendRequest((http, signal) => http.list(signal));
  }
  async add(userId: string) {
    return (await this.friendRequest((http, signal) => http.add(userId, signal))).directConversationId;
  }
}
