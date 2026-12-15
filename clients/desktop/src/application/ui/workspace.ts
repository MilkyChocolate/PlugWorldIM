import { snapshotLoader } from "../sync/snapshots.js";
import { GroupHttp, GroupFailure } from "../../../../shared/protocol-sdk/src/group/http.js";
import { type MemberRow, id, targets } from "../../../../shared/protocol-sdk/src/group/wire.js";
import { translate, type Locale, validLocale } from "../../ui/i18n/resources.js";
import { Repository } from "../../../../shared/protocol-sdk/src/storage/repository.js";
import { SyncFailure } from "../../../../shared/protocol-sdk/src/sync/wire.js";
import { SyncHttp } from "../../../../shared/protocol-sdk/src/sync/http.js";
import { WireFailure } from "../../../../shared/protocol-sdk/src/send/wire.js";
import { accountRepository } from "../accountSend.js";
import { SendStorageFailure, SendApplication, type Session } from "../send.js";
import { SyncApplication } from "../sync/application.js";
import { Auth, ApiFailure, type Friend, type User, origin, server } from "./auth.js";
import {
  NativeCapabilityFailure,
  NativeTransportFailure,
  appearance,
  language,
  trayText,
  shortcutAvailable,
  defaults,
  nativeFetch,
  notify,
  type Appearance,
} from "./native.js";
interface GroupRequest {
  readonly requestId: string;
  readonly targets: readonly string[];
  readonly conversation?: string;
}
const initialGroups = {
  groupBusy: false,
  groupStatus: "idle" as const,
  groupError: "",
  groupSuccessRevision: 0,
  pendingGroup: null,
};
export interface WorkspaceState {
  groupBusy: boolean;
  groupStatus: "idle" | "loading" | "unconfirmed" | "success" | "rejected";
  groupError: string;
  groupSuccessRevision: number;
  pendingGroup: GroupRequest | null;
  groups: MemberRow[];
  language: Locale;
  languageStored: boolean;
  shortcutAvailable: boolean;
  appearance: Appearance;
  busy: boolean;
  error: string | null;
  session: Session | null;
  offlineAccount: string | null;
  profile: User | null;
  friendsStatus: "loading" | "ready" | "error";
  friends: Friend[];
  results: User[];
  conversations: string[];
  selected: string;
  messages: ReadonlyArray<ReadonlyArray<string | null>>;
  connection: string;
  sync: string;
  unavailable: readonly string[];
  page: "Chat" | "Friends" | "Settings";
  endpoint: string;
  previews: Record<string, { text: string; time: number }>;
}
export class Workspace {
  state: WorkspaceState = {
    ...initialGroups,
    groups: [],
    language: "en",
    languageStored: true,
    shortcutAvailable: false,
    appearance: defaults,
    busy: false,
    error: null,
    session: null,
    offlineAccount: null,
    profile: null,
    friendsStatus: "loading",
    friends: [],
    results: [],
    conversations: [],
    selected: "",
    messages: [],
    connection: "offline",
    sync: "idle",
    unavailable: [],
    page: "Chat",
    endpoint: server,
    previews: {},
  };
  private listeners = new Set<() => void>();
  private auth: Auth | null = null;
  private sync: SyncApplication | null = null;
  private offlineRepository: Repository | null = null;
  private generation = 0;
  private operation = 0;
  private detach: (() => void)[] = [];
  private repository: Repository | null = null;
  private listRevision = 0;
  private activity = new Map<string, number>();
  private groupController = new AbortController();
  private memberRevision = 0;
  private friendRevision = 0;
  private refreshing = false;
  private refreshTimer: ReturnType<typeof setInterval> | null = null;
  observe = (fn: () => void) => {
    this.listeners.add(fn);
    return () => {
      this.listeners.delete(fn);
    };
  };
  snapshot = () => this.state;
  private publish(value: Partial<WorkspaceState>) {
    this.state = { ...this.state, ...value };
    for (const listener of this.listeners) listener();
  }
  private languageRevision = 0;
  async start() {
    const revision = this.languageRevision;
    const value = await language.load();
    if (revision === this.languageRevision) this.publish({ language: value });
    await this.updateTray();
    try {
      this.publish({ shortcutAvailable: await shortcutAvailable(), appearance: await appearance.load() });
    } catch (error) {
      this.failure(error);
      this.publish({ error: "Appearance could not be loaded" });
    }
  }
  private trayWrites: Promise<void> = Promise.resolve();
  private updateTray() {
    const revision = this.languageRevision;
    this.trayWrites = this.trayWrites.then(async () => {
      if (revision !== this.languageRevision) return;
      const t = (key: string) => translate(this.state.language, key);
      try {
        await trayText(t("tray.open"), t("tray.hide"), t("tray.quit"), t("tray.tooltip"));
      } catch (error) {
        this.failure(error);
        if (revision === this.languageRevision) this.publish({ error: "Operation unavailable" });
      }
    });
    return this.trayWrites;
  }
  private languageWrites: Promise<void> = Promise.resolve();
  selectLanguage(value: Locale) {
    if (!validLocale(value)) return Promise.resolve();
    const revision = ++this.languageRevision;
    this.publish({ language: value, languageStored: true });
    const tray = this.updateTray();
    this.languageWrites = this.languageWrites.then(async () => {
      try {
        await language.save(value);
        if (revision === this.languageRevision) this.publish({ languageStored: true });
      } catch (error) {
        this.failure(error);
        if (revision === this.languageRevision) this.publish({ languageStored: false });
      }
    });
    return Promise.all([this.languageWrites, tray]).then(() => {});
  }
  page(page: WorkspaceState["page"]) {
    this.publish({ page, error: null });
  }
  async testNotification() {
    try {
      await notify("PlugWorldIM", translate(this.state.language, "notify.ready"));
    } catch (error) {
      this.failure(error);
      this.publish({ error: "System notification unavailable" });
    }
  }
  private appearanceWrites: Promise<void> = Promise.resolve();
  preferences(value: Appearance) {
    this.publish({ appearance: value, error: null });
    this.appearanceWrites = this.appearanceWrites.then(async () => {
      try {
        await appearance.save(value);
      } catch (error) {
        this.failure(error);
        this.publish({ error: "Appearance could not be saved" });
      }
    });
    return this.appearanceWrites;
  }
  private async stop(renewal?: Session) {
    this.generation++;
    this.groupController.abort();
    this.groupController = new AbortController();
    if (this.refreshTimer) clearInterval(this.refreshTimer);
    this.refreshTimer = null;
    this.detach.forEach((fn) => fn());
    this.detach = [];
    const old = this.sync;
    this.sync = null;
    this.offlineRepository = null;
    this.friendRevision++;
    this.listRevision++;
    const failures: unknown[] = [];
    try {
      if (renewal) {
        // Shell owns the draft. Even a transient empty owner or selection discards it.
        this.publish({
          session: renewal,
          connection: "offline",
          sync: "idle",
          groupBusy: false,
          ...(this.state.pendingGroup && { groupStatus: "unconfirmed", groupError: "group.unconfirmed" }),
        });
      } else {
        this.repository = null;
        this.activity.clear();
        this.publish({
          ...initialGroups,
          groups: [],
          page: "Chat",
          session: null,
          offlineAccount: null,
          profile: null,
          friendsStatus: "loading",
          friends: [],
          results: [],
          conversations: [],
          selected: "",
          messages: [],
          connection: "offline",
          sync: "idle",
          unavailable: [],
          previews: {},
        });
      }
    } catch (error) {
      failures.push(error);
    }
    try {
      await old?.close();
    } catch (error) {
      if (!failures.includes(error)) failures.push(error);
    }
    if (failures.length === 1) throw failures[0];
    if (failures.length > 1) throw new AggregateError(failures, "Workspace retirement failed");
  }
  private groupsClient(session: Session) {
    return new GroupHttp(
      this.state.endpoint,
      session.userId,
      session.accessToken,
      nativeFetch,
      (error) => error instanceof NativeTransportFailure || error instanceof DOMException,
    );
  }

  dismissGroupError() {
    if (!this.state.groupBusy && !this.state.pendingGroup)
      this.publish({ groupStatus: "idle", groupError: "" });
  }
  abandonGroup() {
    if (!this.state.groupBusy) this.publish({ pendingGroup: null, groupStatus: "idle", groupError: "" });
  }

  async createGroup(ids: string[], conversation?: string) {
    const { session, groupBusy, pendingGroup } = this.state;
    if (!session || groupBusy || pendingGroup) return;
    let request: GroupRequest;
    try {
      request = Object.freeze({
        requestId: crypto.randomUUID(),
        targets: Object.freeze(targets(ids, session.userId)),
        conversation: conversation === undefined ? undefined : id(conversation),
      });
    } catch (error) {
      if (!(error instanceof WireFailure)) throw error;
      this.publish({ groupStatus: "rejected", groupError: "group.invalid" });
      return;
    }
    await this.submitGroup(session, request);
  }
  async retryGroup() {
    const { session, groupBusy, pendingGroup } = this.state;
    if (session && !groupBusy && pendingGroup) await this.submitGroup(session, pendingGroup);
  }

  private async groupAuthFailure(error: GroupFailure) {
    if (error.kind !== "authentication") return;
    if (error.code === "AUTH_TOKEN_EXPIRED") await this.refresh();
    else await this.expire();
  }

  private async submitGroup(session: Session, request: GroupRequest) {
    const { signal } = this.groupController;
    this.publish({ groupBusy: true, groupStatus: "loading", groupError: "", pendingGroup: request });
    let result;
    try {
      result = await this.groupsClient(session).mutate(
        request.requestId,
        request.targets,
        signal,
        request.conversation,
      );
    } catch (error) {
      if (signal.aborted) return;
      if (error instanceof GroupFailure && error.kind === "rejected") {
        const key =
          error.code === "GROUP_REQUEST_CONFLICT"
            ? "group.conflict"
            : error.code === "AUTHORIZATION_DENIED"
              ? "group.denied"
              : "group.invalid";
        this.publish({ pendingGroup: null, groupBusy: false, groupStatus: "rejected", groupError: key });
        return;
      }
      // The write may already have committed. Never invent a new request ID on retry.
      this.publish({ groupBusy: false, groupStatus: "unconfirmed", groupError: "group.unconfirmed" });
      if (!(error instanceof GroupFailure)) throw error;
      await this.groupAuthFailure(error);
      return;
    }
    if (signal.aborted) return;
    this.publish({
      pendingGroup: null,
      groupStatus: "success",
      groupError: result.addedMemberUserIds.length ? "group.success" : "group.noChange",
      groupSuccessRevision: this.state.groupSuccessRevision + 1,
    });
    await this.loadGroups(session, signal, {
      conversationId: result.conversationId,
      targets: request.targets,
    });
  }

  async refreshGroups() {
    const { session, groupBusy } = this.state;
    if (!session || groupBusy) return;
    const { signal } = this.groupController;
    this.publish({
      groupBusy: true,
      ...(!this.state.pendingGroup && { groupStatus: "loading", groupError: "" }),
    });
    await this.loadGroups(session, signal);
  }

  // Manual scans also work before the incremental sync routes are available.
  // Keep a confirmed write separate from the outcome of its follow-up read.
  private async loadGroups(
    session: Session,
    signal: AbortSignal,
    confirmed?: { conversationId: string; targets: readonly string[] },
  ) {
    const repo = this.repository!;
    const pending = !!this.state.pendingGroup;
    try {
      const client = this.groupsClient(session);
      const version = await repo.membersVersion();
      const rows = await client.allMembers(signal);
      if (signal.aborted) return;
      if (confirmed) {
        // A replay lists only the original additions. Check all selected users
        // against this group after the last page, including existing members.
        const missing = new Set(confirmed.targets);
        for (const row of rows) {
          if (row.kind === "GROUP" && row.conversationId === confirmed.conversationId)
            missing.delete(row.member.user.userId);
        }
        if (missing.size) throw new WireFailure();
      }
      await repo.replaceMembers(session.userId, rows, version);
      if (signal.aborted) return;
      await this.readContacts(repo, this.generation);
      if (!signal.aborted && !confirmed && !pending) this.publish({ groupStatus: "idle" });
    } catch (error) {
      if (signal.aborted) return;
      if (!(
        error instanceof SendStorageFailure ||
        error instanceof GroupFailure ||
        error instanceof WireFailure
      ))
        throw error;
      if (!pending)
        this.publish({ groupStatus: confirmed ? "success" : "idle", groupError: "group.loadFailed" });
      if (error instanceof GroupFailure) await this.groupAuthFailure(error);
    } finally {
      if (!signal.aborted) this.publish({ groupBusy: false });
    }
  }
  private async readContacts(repo: Repository, g: number) {
    if (g !== this.generation) return;
    const revision = ++this.memberRevision,
      friendRevision = this.friendRevision;
    try {
      const [groups, friends] = await Promise.all([repo.members(), repo.friends()]);
      if (g === this.generation && revision === this.memberRevision) {
        this.publish({ groups, ...(friendRevision === this.friendRevision && { friends }) });
        await this.updateList(repo, g);
      }
    } catch (error) {
      this.failure(error, g === this.generation);
    }
  }
  private async bind(session: Session, op: number) {
    if (op !== this.operation) return;
    const current = this.state.session;
    const existing =
      current?.userId === session.userId &&
      current.sessionId === session.sessionId &&
      current.sessionEpoch === session.sessionEpoch
        ? this.repository
        : null;
    await this.stop(existing ? session : undefined);
    if (op !== this.operation) return;
    const owner = this.auth,
      g = this.generation,
      active = () => g === this.generation && op === this.operation,
      repo = existing ?? accountRepository(session.userId);
    if (!existing) {
      await repo.initialize();
      await repo.recoverPending();
      if (!active()) return;
    }
    const send = new SendApplication(repo, session);
    send.onSessionNotice = (reason) => {
      if (!active()) return;
      if (reason === "AUTH_TOKEN_EXPIRED") void this.refresh();
      else
        void this.expire(
          reason === "REPLACED" ? "auth.replaced" : reason === "LOGOUT" ? "auth.loggedOut" : "auth.expired",
        );
    };
    this.repository = repo;
    const sync = new SyncApplication(
      send,
      new SyncHttp(
        this.state.endpoint,
        session,
        nativeFetch,
        undefined,
        (error) => error instanceof NativeTransportFailure || error instanceof DOMException,
      ),
      snapshotLoader(
        this.state.endpoint,
        session,
        nativeFetch,
        (error) => error instanceof NativeTransportFailure,
        repo,
      ),
    );
    this.sync = sync;
    if (!existing) {
      const [conversations, friends] = await Promise.all([repo.conversationIds(), repo.friends()]);
      if (!active()) return;
      this.publish({ session, friends, conversations, error: null });
    }
    this.detach.push(
      send.observe((s) => {
        if (active()) {
          this.publish({
            connection: s.connection,
            ...(s.error
              ? {
                  error:
                    s.error === "storage"
                      ? "Local history unavailable"
                      : s.error === "protocol"
                        ? "Protocol error"
                        : s.error,
                }
              : {}),
          });
          void this.updateList(repo, g);
        }
      }),
    );
    this.detach.push(
      sync.observe((s) => {
        if (!active()) return;
        this.publish({
          sync: s.status,
          unavailable: s.unavailable,
          ...(s.error ? { error: "Sync " + s.error } : {}),
        });
        if (s.error === "authentication") void this.expire();
        else if (s.error === "access_expired") void this.refresh();
        // A later history request can fail after a user page has committed.
        if (s.status === "idle" || s.status === "failed") void this.readContacts(repo, g);
      }),
    );
    this.detach.push(
      send.observeDelivery(() => {
        if (active() && document.visibilityState !== "visible")
          void notify("PlugWorldIM", translate(this.state.language, "notify.activity")).catch((error) => {
            if (!(error instanceof NativeCapabilityFailure)) throw error;
            if (active()) this.publish({ error: "System notification unavailable" });
          });
      }),
    );
    if (this.state.selected) {
      // Reopen locally. The fresh socket starts synchronization once it is bound.
      try {
        await sync.selectConversation(this.state.selected);
      } catch (error) {
        this.failure(error, active());
      }
      if (!active()) return;
    }
    await this.updateList(repo, g);
    if (!active()) return;
    send.connect(this.state.endpoint.replace(/^https:/, "wss:") + "/v1/ws");
    void this.refreshGroups();
    this.refreshTimer = setInterval(() => {
      if (active() && this.auth?.needsRefresh()) void this.refresh();
    }, 30000);
    try {
      const profile = await owner!.profile();
      if (!active()) return;
      this.publish({ profile });
      await this.refreshFriends(repo, g);
    } catch (error) {
      this.failure(error, active());
      if (active() && this.state.friendsStatus === "loading") this.publish({ friendsStatus: "error" });
    }
  }
  async reloadFriends() {
    if (!this.repository || !this.state.session || this.state.busy || this.state.friendsStatus === "loading")
      return;
    const repo = this.repository,
      g = this.generation;
    this.publish({ error: null });
    await this.refreshFriends(repo, g);
  }

  // A standalone read may race a sync page. Compare the version observed
  // before sending the request and never acknowledge events in this path.
  private async refreshFriends(
    repo: Repository,
    g: number,
    added?: { userId: string; conversation: string },
  ) {
    const owner = this.auth,
      session = this.state.session;
    if (!owner || !session || g !== this.generation) return false;
    const revision = ++this.friendRevision;
    const active = () => g === this.generation && owner === this.auth && revision === this.friendRevision;
    try {
      this.publish({ friendsStatus: "loading" });
      const version = await repo.friendsVersion();
      if (!active()) return false;
      const friends = await owner.friends();
      if (!active()) return false;
      if (
        added &&
        !friends.some((f) => f.user.userId === added.userId && f.directConversationId === added.conversation)
      )
        throw new WireFailure();
      await repo.replaceFriends(session.userId, friends, version);
      if (!active()) return false;
      // A cache read started before this commit must not replace the new list.
      this.friendRevision++;
      this.publish({ friends, friendsStatus: "ready" });
    } catch (error) {
      this.failure(error, active());
      if (active()) this.publish({ friendsStatus: "error" });
      return false;
    }
    await this.updateList(repo, g);
    return g === this.generation && owner === this.auth;
  }
  report(error: unknown) {
    this.failure(error);
  }
  private failure(error: unknown, active = true) {
    const failures = error instanceof AggregateError ? error.errors : [error];
    if (
      !failures.length ||
      !failures.every(
        (root) =>
          root instanceof ApiFailure ||
          root instanceof WireFailure ||
          root instanceof SyncFailure ||
          root instanceof SendStorageFailure ||
          root instanceof NativeCapabilityFailure,
      )
    )
      throw error;
    if (!active) return;
    const authentication = failures.find((err): err is ApiFailure => err instanceof ApiFailure);
    try {
      this.publish({ error: authentication ? authentication.message : "Operation unavailable" });
    } catch (observer) {
      if (observer === error) throw error;
      throw new AggregateError([error, observer], "Operation and observer failed");
    }
    if (authentication?.kind === "access_expired") void this.refresh();
    else if (authentication?.kind === "session_expired") void this.expire();
  }
  private async updateList(repo: Repository, g: number) {
    const revision = ++this.listRevision;
    try {
      const ids = [
        ...new Set([
          ...(await repo.conversationIds()),
          ...this.state.friends.map((f) => f.directConversationId),
          ...this.state.groups.map((r) => r.conversationId),
        ]),
      ];
      const settled = await Promise.allSettled(
        ids.map(async (id) => {
          const rows = await repo.messages(id);
          const last = rows.at(-1);
          const time = rows.reduce(
            (last, m) => (m[6] ? Math.max(last, Date.parse(m[6])) : last),
            this.activity.get(id) ?? 0,
          );
          return [id, { text: last?.[2] ?? "", time }, rows] as const;
        }),
      );
      const failures = [
        ...new Set(settled.filter((result) => result.status === "rejected").map((result) => result.reason)),
      ];
      if (failures.length === 1) throw failures[0];
      if (failures.length > 1) throw new AggregateError(failures, "Conversation history failed");
      const entries = settled.filter((result) => result.status === "fulfilled").map((result) => result.value);
      if (g !== this.generation || revision !== this.listRevision) return;
      const previews = Object.fromEntries(entries.map(([id, preview]) => [id, preview]));
      ids.sort((a, b) => previews[b].time - previews[a].time || a.localeCompare(b));
      this.publish({
        conversations: ids,
        previews,
        messages: entries.find((e) => e[0] === this.state.selected)?.[2] ?? [],
      });
    } catch (error) {
      this.failure(error, g === this.generation && revision === this.listRevision);
      if (g === this.generation && revision === this.listRevision)
        this.publish({ error: "Conversation history unavailable" });
    }
  }
  async register(username: string, password: string, confirmation: string) {
    if (this.state.busy) return false;
    if (password !== confirmation) {
      this.publish({ error: "Passwords do not match" });
      return false;
    }
    if (
      !/^[A-Za-z0-9][A-Za-z0-9._-]{2,63}$/.test(username) ||
      [...password].length < 12 ||
      [...password].length > 256
    ) {
      this.publish({ error: "Use a 3–64 character username and a 12–256 character password" });
      return false;
    }
    const op = ++this.operation;
    let completed = false,
      failed = false,
      rejected = false,
      failure: unknown;
    try {
      this.publish({ busy: true, error: null });
      await new Auth(this.state.endpoint).register(username, password);
      completed = op === this.operation;
    } catch (error) {
      failed = true;
      failure = error;
      try {
        this.failure(error, op === this.operation);
      } catch (propagated) {
        failure = propagated;
        rejected = true;
      }
    } finally {
      if (op === this.operation)
        try {
          this.publish({ busy: false });
        } catch (error) {
          failure =
            failed && error !== failure
              ? new AggregateError([failure, error], "Registration and observer failed")
              : error;
          rejected = true;
        }
    }
    if (rejected) throw failure;
    return completed;
  }
  async login(endpoint: string, username: string, password: string) {
    if (this.state.busy) return;
    const op = ++this.operation;
    let failed = false,
      failure: unknown;
    try {
      this.publish({ busy: true, error: null });
      await this.stop();
      await this.auth?.clear();
      if (op !== this.operation) return;
      const base = origin(endpoint);
      this.publish({ endpoint: base });
      const owner = new Auth(base);
      this.auth = owner;
      const session = await owner.login(username, password);
      if (op === this.operation) await this.bind(session, op);
    } catch (error) {
      failed = true;
      failure = error;
    } finally {
      if (op === this.operation)
        try {
          this.publish({ busy: false });
        } catch (error) {
          failure =
            failed && error !== failure
              ? new AggregateError([failure, error], "Login and observer failed")
              : error;
          failed = true;
        }
    }
    if (failed) this.failure(failure, op === this.operation);
  }
  async restore(endpoint: string) {
    if (this.state.busy) return;
    const op = ++this.operation;
    let failed = false,
      failure: unknown;
    try {
      this.publish({ busy: true, error: null });
      await this.stop();
      const base = origin(endpoint);
      this.publish({ endpoint: base });
      const auth = new Auth(base);
      this.auth = auth;
      const account = await auth.savedAccount();
      if (op !== this.operation) return;
      if (!account) this.publish({ error: "No saved session for this server" });
      else {
        const repo = accountRepository(account);
        await repo.initialize();
        await repo.recoverPending();
        const ids = await repo.conversationIds(),
          selected = "",
          messages: ReadonlyArray<ReadonlyArray<string | null>> = [];
        if (op !== this.operation) return;
        this.offlineRepository = repo;
        const friends = await repo.friends(),
          groups = await repo.members();
        if (op !== this.operation) return;
        this.publish({
          offlineAccount: account,
          friends,
          groups,
          friendsStatus: "ready",
          conversations: ids,
          selected,
          messages,
          error: "Showing saved history while the secure session resumes",
        });
        await this.updateList(repo, this.generation);
        const session = await auth.refresh();
        if (op === this.operation) await this.bind(session, op);
      }
    } catch (error) {
      failed = true;
      failure = error;
    } finally {
      if (op === this.operation)
        try {
          this.publish({ busy: false });
        } catch (error) {
          failure =
            failed && error !== failure
              ? new AggregateError([failure, error], "Restore and observer failed")
              : error;
          failed = true;
        }
    }
    if (failed) this.failure(failure, op === this.operation);
  }
  async refresh() {
    if (this.state.offlineAccount && !this.state.session) return this.restore(this.state.endpoint);
    if (!this.auth || !this.state.session || this.refreshing) return;
    this.refreshing = true;
    const op = this.operation;
    const owner = this.auth,
      g = this.generation;
    let failed = false,
      failure: unknown;
    try {
      this.publish({ busy: true, error: null });
      const session = await owner.refresh();
      if (op === this.operation) await this.bind(session, op);
    } catch (error) {
      failed = true;
      failure = error;
      if (op === this.operation && owner === this.auth && g === this.generation && !owner.session) {
        this.auth = null;
        try {
          await this.stop();
        } catch (cleanup) {
          if (cleanup !== error)
            failure = new AggregateError([error, cleanup], "Refresh and retirement failed");
        }
      }
    } finally {
      this.refreshing = false;
      if (op === this.operation)
        try {
          this.publish({ busy: false });
        } catch (cleanup) {
          failure =
            failed && cleanup !== failure
              ? new AggregateError([failure, cleanup], "Refresh and observer failed")
              : cleanup;
          failed = true;
        }
    }
    if (failed) this.failure(failure, op === this.operation);
  }
  async expire(message = "auth.expired") {
    const op = ++this.operation,
      owner = this.auth;
    this.auth = null;
    const failures: unknown[] = [];
    let cleanupFailed = false;
    this.publish({ busy: true });
    try {
      await this.stop();
    } catch (error) {
      failures.push(error);
    }
    try {
      await owner?.clear();
    } catch (error) {
      cleanupFailed = true;
      if (!failures.includes(error)) failures.push(error);
    }
    if (op === this.operation)
      try {
        this.publish({
          busy: false,
          error: cleanupFailed ? "Session expired; secure credential cleanup failed" : message,
        });
      } catch (error) {
        if (!failures.includes(error)) failures.push(error);
      }
    if (failures.length)
      this.failure(
        failures.length === 1 ? failures[0] : new AggregateError(failures, "Expiry cleanup failed"),
        false,
      );
  }
  async logout() {
    const op = ++this.operation,
      auth = this.auth;
    this.auth = null;
    const failures: unknown[] = [];
    try {
      this.publish({ busy: true });
    } catch (error) {
      failures.push(error);
    }
    const settled = await Promise.allSettled([auth?.logout(), this.stop()]);
    for (const result of settled)
      if (result.status === "rejected" && !failures.includes(result.reason)) failures.push(result.reason);
    if (op === this.operation)
      try {
        this.publish({ busy: false, ...(!failures.length ? { error: null } : {}) });
      } catch (error) {
        if (!failures.includes(error)) failures.push(error);
      }
    if (failures.length) {
      const failure =
        failures.length === 1 ? failures[0] : new AggregateError(failures, "Logout retirement failed");
      this.failure(failure, op === this.operation);
    }
  }
  closeConversation() {
    this.publish({ selected: "", messages: [] });
  }
  async open(id: string) {
    if (this.state.page === "Chat" && this.state.selected === id) {
      this.closeConversation();
      return;
    }
    const g = this.generation;
    this.publish({ selected: id, page: "Chat", messages: [], error: null });
    try {
      if (this.offlineRepository) {
        const messages = await this.offlineRepository.messages(id);
        if (g === this.generation && this.state.selected === id) this.publish({ messages });
      } else await this.sync?.openConversation(id);
    } catch (error) {
      this.failure(error, g === this.generation);
      if (g === this.generation) this.publish({ error: "Sync unavailable; showing local history" });
    }
  }
  async send(text: string) {
    if (!this.state.selected || !this.sync) return false;
    const g = this.generation,
      owner = this.sync;
    try {
      const id = this.state.selected;
      await owner.send.send(id, text);
      if (g === this.generation) {
        this.activity.set(id, Date.now());
        if (this.repository) await this.updateList(this.repository, g);
        return this.state.selected === id;
      }
      return false;
    } catch (error) {
      this.failure(error, g === this.generation);
      if (g === this.generation) this.publish({ error: "Message could not be saved" });
      return false;
    }
  }
  async retry(id: string) {
    const g = this.generation,
      owner = this.sync;
    if (!owner) return;
    try {
      await owner.send.retry(this.state.selected, id);
    } catch (error) {
      this.failure(error, g === this.generation);
      if (g === this.generation) this.publish({ error: "Retry unavailable" });
    }
  }
  async reconnect() {
    const g = this.generation,
      owner = this.sync;
    if (!owner) return;
    try {
      owner.send.connect(this.state.endpoint.replace(/^https:/, "wss:") + "/v1/ws");
      await owner.synchronize();
    } catch (error) {
      this.failure(error, g === this.generation);
      if (g === this.generation) this.publish({ error: "Connection unavailable" });
    }
  }
  disconnect() {
    this.sync?.send.disconnect();
  }
  async search(query: string) {
    if (!this.auth || !this.state.session || this.state.busy) return;
    const auth = this.auth,
      g = this.generation;
    let failed = false,
      rejected = false,
      failure: unknown;
    try {
      this.publish({ busy: true, results: [], error: null });
      const results = await auth.search(query);
      if (g === this.generation) this.publish({ results });
    } catch (error) {
      failed = true;
      failure = error;
      try {
        this.failure(error, g === this.generation);
      } catch (propagated) {
        failure = propagated;
        rejected = true;
      }
    } finally {
      if (g === this.generation)
        try {
          this.publish({ busy: false });
        } catch (error) {
          failure =
            failed && error !== failure
              ? new AggregateError([failure, error], "Search and observer failed")
              : error;
          rejected = true;
        }
    }
    if (rejected) throw failure;
  }
  async add(id: string) {
    if (!this.auth || !this.repository || !this.state.session || this.state.busy) return;
    const auth = this.auth,
      repo = this.repository,
      g = this.generation;
    let failed = false,
      rejected = false,
      failure: unknown;
    try {
      this.publish({ busy: true, error: null });
      const conversation = await auth.add(id);
      if (g !== this.generation || auth !== this.auth) return;
      if (await this.refreshFriends(repo, g, { userId: id, conversation })) {
        if (g === this.generation && auth === this.auth) await this.open(conversation);
      }
    } catch (error) {
      failed = true;
      failure = error;
      try {
        this.failure(error, g === this.generation && auth === this.auth);
      } catch (propagated) {
        failure = propagated;
        rejected = true;
      }
    } finally {
      if (g === this.generation && auth === this.auth)
        try {
          this.publish({ busy: false });
        } catch (error) {
          failure =
            failed && error !== failure
              ? new AggregateError([failure, error], "Friend add and observer failed")
              : error;
          rejected = true;
        }
    }
    if (rejected) throw failure;
  }
}
