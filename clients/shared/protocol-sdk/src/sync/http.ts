import { positive, uuid, WireFailure } from "../send/wire.js";
import { isTransport, origin, readJson } from "../http.js";
import {
  SyncFailure,
  errorResponse,
  userRequest,
  conversationRequest,
  userPage,
  conversationPage,
} from "./wire.js";

export interface SyncSession {
  userId: string;
  sessionId: string;
  sessionEpoch: bigint;
  accessToken: string;
}

export class SyncHttp {
  private readonly session: Readonly<SyncSession>;
  private readonly base: string;

  constructor(
    endpoint: string,
    session: SyncSession,
    private readonly fetcher: typeof fetch = fetch,
    private readonly id: () => string = () => crypto.randomUUID(),
    private readonly transport: (error: unknown) => boolean = isTransport,
  ) {
    this.session = Object.freeze({ ...session });
    try {
      this.base = origin(endpoint, this.session.accessToken);
      uuid(this.session.userId);
      uuid(this.session.sessionId);
      positive(this.session.sessionEpoch);
    } catch (error) {
      if (error instanceof WireFailure) throw new SyncFailure("protocol");
      throw error;
    }
  }

  matchesSession(check: (s: Readonly<SyncSession>) => boolean): boolean {
    return check(this.session);
  }

  private async post(path: string, body: string, requestId: string, signal: AbortSignal): Promise<string> {
    try {
      const response = await this.fetcher(this.base + path, {
        method: "POST",
        body,
        signal,
        redirect: "error",
        credentials: "omit",
        cache: "no-store",
        headers: { Authorization: "Bearer " + this.session.accessToken, "Content-Type": "application/json" },
      });
      if (response.status >= 500) throw new SyncFailure("transport");
      const raw = await readJson(response);
      if (response.status !== 200)
        throw errorResponse(raw, requestId, response.status, path.endsWith("conversation"));
      return raw;
    } catch (error) {
      if (error instanceof WireFailure) throw new SyncFailure("protocol");
      if (this.transport(error) || isTransport(error)) throw new SyncFailure("transport");
      throw error;
    }
  }

  async user(inputCursor: string, signal: AbortSignal) {
    const requestId = uuid(this.id());
    const raw = await this.post("/v1/sync/user", userRequest(requestId, inputCursor), requestId, signal);
    return userPage(raw, requestId, inputCursor);
  }

  async conversation(c: string, afterSeq: bigint, signal: AbortSignal) {
    const requestId = uuid(this.id());
    const conversationId = uuid(c);
    const body = conversationRequest(requestId, conversationId, afterSeq);
    const raw = await this.post("/v1/sync/conversation", body, requestId, signal);
    return conversationPage(raw, requestId, conversationId, afterSeq);
  }
}
