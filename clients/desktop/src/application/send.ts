import { Repository } from "../../../shared/protocol-sdk/src/storage/repository.js";
import type {
  LocalMessage,
  ServerMessage,
  Committed,
  UserPage,
  RealtimeMessage,
  UserSnapshots,
} from "../../../shared/protocol-sdk/src/storage/models.js";
import { WireFailure, content, decode, envelope, uuid } from "../../../shared/protocol-sdk/src/send/wire.js";
export class SendStorageFailure extends Error {
  constructor(cause: unknown) {
    super("Send storage operation failed", { cause });
  }
}
export interface Session {
  userId: string;
  sessionId: string;
  sessionEpoch: bigint;
  accessToken: string;
}
export type SessionNotice = "AUTH_TOKEN_EXPIRED" | "REPLACED" | "LOGOUT" | "REVOKED";
export interface Socket {
  onopen: ((event: Event) => void) | null;
  onmessage: ((event: MessageEvent<unknown>) => void) | null;
  onclose: ((event: CloseEvent) => void) | null;
  onerror: ((event: Event) => void) | null;
  send(text: string): void;
  close(): void;
}
export interface SendState {
  connection: "offline" | "binding" | "ready";
  messages: ReadonlyArray<ReadonlyArray<string | null>>;
  error:
    | "storage"
    | "protocol"
    | "MESSAGE_REQUEST_CONFLICT"
    | "MESSAGE_COMMIT_FAILED"
    | "AUTHORIZATION_DENIED"
    | null;
}
// Each instance owns exactly one account/session. Retiring it cannot publish into
// a replacement account. All Repository operations and confirmations are ordered.
export class SendApplication {
  private socket: Socket | null = null;
  private generation = 0;
  private binding = "";
  private bound = false;
  private retired = false;
  private queue: Promise<void> = Promise.resolve();
  private attempts = new Map<
    string,
    { message: LocalMessage; generation: number; timer: ReturnType<typeof setTimeout> | null; sent: boolean }
  >();
  // Only successful socket writes qualify for a commit. Keep just their keys
  // after a timeout, independent of the timer or a failed retry on this socket.
  private awaitingCommit = new Set<string>();
  onSessionNotice?: (reason: SessionNotice) => void;
  // RID -> sole Conversation, or null once ambiguous on this connection. Keep
  // settled identities until disconnect so delayed rejects remain unattributable.
  private requestConversations = new Map<string, string | null>();
  private listeners = new Set<(state: SendState) => void>();
  private deliveries = new Set<(conversationId: string, seq: bigint) => void>();
  private conversation = "";
  private current: SendState = { connection: "offline", messages: [], error: null };
  private readonly session: Readonly<Session>;
  constructor(
    readonly repository: Repository,
    session: Session,
    private factory: (url: string) => Socket = (url) => new WebSocket(url),
    private timeoutMs = 15000,
    private id: () => string = () => crypto.randomUUID(),
  ) {
    this.session = Object.freeze({
      ...session,
      userId: uuid(session.userId),
      sessionId: uuid(session.sessionId),
    });
    if (session.sessionEpoch < 1n || !session.accessToken || timeoutMs < 1)
      throw new Error("Invalid send session");
  }
  matchesSession(s: Session): boolean {
    return (
      s.userId === this.session.userId &&
      s.sessionId === this.session.sessionId &&
      s.sessionEpoch === this.session.sessionEpoch &&
      s.accessToken === this.session.accessToken
    );
  }
  get state(): SendState {
    return this.current;
  }
  observe(listener: (state: SendState) => void): () => void {
    this.listeners.add(listener);
    listener(this.current);
    return () => this.listeners.delete(listener);
  }
  observeDelivery(listener: (conversationId: string, seq: bigint) => void): () => void {
    this.deliveries.add(listener);
    return () => this.deliveries.delete(listener);
  }
  private delivered(c: string, n: bigint): void {
    if (!this.retired) for (const listener of this.deliveries) listener(c, n);
  }
  private publish(state: SendState): void {
    if (this.retired) return;
    this.current = Object.freeze({
      ...state,
      messages: Object.freeze(state.messages.map((r) => Object.freeze([...r]))),
    });
    for (const listener of this.listeners) listener(this.current);
  }
  private async storage<T>(action: () => Promise<T>): Promise<T> {
    try {
      return await action();
    } catch (error) {
      if (
        typeof error === "string" &&
        [
          "Storage directory unavailable",
          "Storage open failed",
          "Storage read open failed",
          "Transaction start failed",
          "Transaction rollback failed",
          "Transaction commit failed",
          "Storage statement rejected",
          "Storage query rejected",
          "Storage result unavailable",
          "Storage result type rejected",
          "Read-only setup failed",
          "Read-only reset failed",
        ].includes(error)
      )
        throw new SendStorageFailure(error);
      throw error;
    }
  }
  private serial(action: () => Promise<void>): Promise<void> {
    const result = this.queue.then(action);
    this.queue = result.catch((error) => {
      if (error instanceof WireFailure) {
        this.publish({ ...this.current, error: "protocol" });
        return;
      }
      if (!(error instanceof SendStorageFailure)) throw error;
      this.publish({ ...this.current, error: "storage" });
    });
    return result;
  }
  async idle(): Promise<void> {
    await this.queue;
  }
  private async refresh(): Promise<void> {
    const messages = this.conversation
      ? await this.storage(() => this.repository.messages(this.conversation))
      : [];
    this.publish({ ...this.current, messages });
  }
  async openConversation(conversationId: string): Promise<void> {
    return this.serial(async () => {
      if (this.retired) return;
      this.conversation = uuid(conversationId);
      await this.refresh();
    });
  }
  connect(endpoint: string): void {
    if (this.retired) throw new Error("Send application retired");
    const url = new URL(endpoint);
    if (url.protocol !== "wss:" || url.username || url.password || url.search || url.hash)
      throw new Error("Invalid WSS endpoint");
    this.disconnect();
    const generation = ++this.generation;
    this.binding = uuid(this.id());
    this.bound = false;
    const socket = this.factory(url.href);
    this.socket = socket;
    this.publish({ ...this.current, connection: "binding" });
    const active = () => !this.retired && this.socket === socket && this.generation === generation;
    socket.onopen = () => {
      if (active()) {
        try {
          socket.send(envelope("auth.bind", this.binding, { accessToken: this.session.accessToken }));
        } catch (error) {
          if (!(error instanceof DOMException)) throw error;
          this.disconnect();
        }
      }
    };
    socket.onmessage = (event) => {
      if (active())
        void this.serial(async () => {
          if (!active()) return;
          if (typeof event.data !== "string") {
            this.protocolFailure();
            return;
          }
          try {
            await this.receive(event.data, generation);
          } catch (error) {
            if (error instanceof WireFailure) this.protocolFailure();
            else throw error;
          }
        }).catch((error) => {
          if (!(error instanceof SendStorageFailure)) throw error;
        });
    };
    socket.onerror = () => {
      if (active()) this.publish({ ...this.current, connection: "offline" });
    };
    socket.onclose = (event) => {
      if (!active()) return;
      this.disconnect();
      if (event.code === 1008 && event.reason === "AUTH_TOKEN_EXPIRED")
        this.onSessionNotice?.("AUTH_TOKEN_EXPIRED");
    };
  }
  private protocolFailure(): void {
    this.disconnect();
    this.publish({ ...this.current, error: "protocol" });
  }
  disconnect(): void {
    const old = this.socket;
    this.socket = null;
    this.bound = false;
    this.generation++;
    this.requestConversations.clear();
    this.awaitingCommit.clear();
    if (old) {
      old.onopen = old.onmessage = old.onclose = old.onerror = null;
      old.close();
    }
    this.publish({ ...this.current, connection: "offline" });
    for (const [key, attempt] of this.attempts) {
      if (attempt.timer) clearTimeout(attempt.timer);
      this.attempts.delete(key);
      void this.serial(async () => {
        await this.storage(() =>
          this.repository.markFailed(attempt.message.conversationId, attempt.message.requestId),
        );
        await this.refresh();
      }).catch((error) => {
        if (!(error instanceof SendStorageFailure)) throw error;
      });
    }
  }
  close(): void {
    this.disconnect();
    this.retired = true;
    this.listeners.clear();
    this.deliveries.clear();
    this.current = { connection: "offline", messages: [], error: null };
  }
  async send(conversationId: string, text: string): Promise<string> {
    const requestId = uuid(this.id());
    const message: LocalMessage = {
      conversationId: uuid(conversationId),
      requestId,
      senderId: this.session.userId,
      content: content({ kind: "TEXT", text }),
    };
    await this.start(message);
    return requestId;
  }
  async retry(conversationId: string, requestId: string): Promise<void> {
    await this.serial(async () => {
      if (this.retired) throw new Error("Send application retired");
      const c = uuid(conversationId),
        r = uuid(requestId),
        row = (await this.storage(() => this.repository.messages(c))).find((row) => row[0] === r);
      if (!row || row[1] !== this.session.userId) throw new WireFailure();
      if (row[3] === "SENT") return;
      await this.begin({
        conversationId: c,
        requestId: r,
        senderId: row[1]!,
        content: content({ kind: "TEXT", text: row[2] }),
      });
    });
  }
  private start(message: LocalMessage): Promise<void> {
    return this.serial(() => this.begin(message));
  }
  private key(message: Pick<LocalMessage, "conversationId" | "requestId">): string {
    return message.conversationId + "/" + message.requestId;
  }
  private async begin(message: LocalMessage): Promise<void> {
    if (this.retired) throw new Error("Send application retired");
    await this.storage(() => this.repository.localSend(message));
    await this.refresh();
    if (this.retired) {
      await this.storage(() => this.repository.markFailed(message.conversationId, message.requestId));
      return;
    }
    const key = this.key(message),
      prior = this.attempts.get(key);
    if (prior?.timer) clearTimeout(prior.timer);
    const attempt = {
      message,
      generation: this.generation,
      timer: null as ReturnType<typeof setTimeout> | null,
      sent: false,
    };
    this.attempts.set(key, attempt);
    if (!this.bound || !this.socket) {
      await this.fail(key, attempt);
      return;
    }
    try {
      this.socket.send(
        envelope("message.send", message.requestId, {
          conversationId: message.conversationId,
          content: message.content,
        }),
      );
      attempt.sent = true;
      this.awaitingCommit.add(key);
    } catch (error) {
      if (!(error instanceof DOMException)) throw error;
      await this.fail(key, attempt);
      return;
    }
    const priorConversation = this.requestConversations.get(message.requestId);
    this.requestConversations.set(
      message.requestId,
      priorConversation === undefined || priorConversation === message.conversationId
        ? message.conversationId
        : null,
    );
    attempt.timer = setTimeout(() => {
      void this.serial(() => this.fail(key, attempt)).catch((error) => {
        if (!(error instanceof SendStorageFailure)) throw error;
      });
    }, this.timeoutMs);
  }
  private async fail(
    key: string,
    attempt: { message: LocalMessage; timer: ReturnType<typeof setTimeout> | null },
  ): Promise<void> {
    if (this.attempts.get(key) !== attempt) return;
    if (attempt.timer) clearTimeout(attempt.timer);
    this.attempts.delete(key);
    await this.storage(() =>
      this.repository.markFailed(attempt.message.conversationId, attempt.message.requestId),
    );
    await this.refresh();
  }
  private clear(c: string, r: string): void {
    const key = c + "/" + r,
      a = this.attempts.get(key);
    this.awaitingCommit.delete(key);
    if (a?.timer) clearTimeout(a.timer);
    this.attempts.delete(key);
  }
  private async receive(raw: string, generation: number): Promise<void> {
    const frame = decode(raw),
      p = frame.payload;
    if (frame.type === "ping") {
      this.socket?.send(envelope("pong", frame.requestId, {}));
      return;
    }
    if (frame.type === "pong") return;
    if (frame.type === "auth.ack") {
      if (frame.requestId === this.binding && !this.bound && p.status === "rejected") {
        const code = (p.error as { code: string }).code;
        if (code === "VALIDATION_FAILED" || code === "PROTOCOL_VERSION_UNSUPPORTED") {
          this.protocolFailure();
          return;
        }
        this.disconnect();
        this.onSessionNotice?.(code === "AUTH_TOKEN_EXPIRED" ? code : "REVOKED");
        return;
      }
      if (
        frame.requestId !== this.binding ||
        p.status !== "bound" ||
        p.userId !== this.session.userId ||
        p.sessionId !== this.session.sessionId ||
        p.clientType !== "DESKTOP" ||
        p.sessionEpoch !== this.session.sessionEpoch ||
        this.bound
      ) {
        this.protocolFailure();
        return;
      }
      this.bound = true;
      this.publish({ ...this.current, connection: "ready" });
      return;
    }
    if (!this.bound) {
      this.protocolFailure();
      return;
    }
    if (frame.type === "session.revoked") {
      if (p.sessionId !== this.session.sessionId) this.protocolFailure();
      else {
        this.disconnect();
        this.onSessionNotice?.(p.reason as SessionNotice);
      }
      return;
    }
    if (frame.type === "message.created") {
      const message = p as unknown as RealtimeMessage;
      await this.storage(() => this.repository.realtime(message));
      await this.refresh();
      this.delivered(message.conversationId, BigInt(message.seq));
      return;
    }
    if (frame.type === "message.ack") {
      if (p.status === "rejected") {
        // Rejection has no Conversation. Ambiguous identities must keep their
        // independent confirmation/timeout paths instead of failing all sends.
        const conversation = this.requestConversations.get(frame.requestId);
        if (!conversation) return;
        const key = conversation + "/" + frame.requestId;
        if (!this.awaitingCommit.delete(key)) return;
        const attempt = this.attempts.get(key);
        const code = (p.error as { code: string }).code;
        if (attempt?.sent && attempt.generation === generation) {
          if (
            code === "AUTH_TOKEN_EXPIRED" ||
            code === "AUTH_SESSION_REVOKED" ||
            code === "AUTH_SESSION_EPOCH_STALE"
          ) {
            this.disconnect();
            this.onSessionNotice?.(code === "AUTH_TOKEN_EXPIRED" ? code : "REVOKED");
            return;
          }
          await this.fail(key, attempt);
        }
        if (
          code === "MESSAGE_REQUEST_CONFLICT" ||
          code === "MESSAGE_COMMIT_FAILED" ||
          code === "AUTHORIZATION_DENIED"
        )
          this.publish({ ...this.current, error: code });
      } else {
        const c = p.conversationId as string,
          key = c + "/" + frame.requestId;
        // An ACK only confirms a send issued by this application; retry reloads
        // the durable intent after restart. Realtime/Sync own other deliveries.
        if (generation !== this.generation || !this.awaitingCommit.has(key)) return;
        await this.storage(() => this.repository.committedAck(frame.requestId, p as unknown as Committed));
        this.clear(c, frame.requestId);
        await this.refresh();
        this.delivered(c, p.seq as bigint);
      }
    }
  }
  async mergeMessages(
    messages: ServerMessage[],
    active: () => boolean = () => true,
    failBeforeAdvance = false,
  ): Promise<void> {
    return this.serial(async () => {
      if (this.retired || !active()) return;
      await this.storage(() => this.repository.syncMessages(messages, failBeforeAdvance));
      for (const m of messages) this.clear(m.conversationId, m.requestId);
      await this.refresh();
    });
  }
  async mergeUserPage(
    page: UserPage,
    expectedCursor: string,
    active: () => boolean,
    snapshots: UserSnapshots,
  ): Promise<void> {
    return this.serial(async () => {
      if (this.retired || !active()) return;
      await this.storage(() => this.repository.userPage(page, expectedCursor, false, snapshots));
    });
  }
}
