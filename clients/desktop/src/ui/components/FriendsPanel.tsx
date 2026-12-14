import { useText } from "../i18n/context.js";
import React from "react";
import type { WorkspaceState } from "../../application/ui/workspace.js";
export function FriendsPanel({
  s,
  query,
  setQuery,
  search,
  add,
  reloadFriends,
  open,
  run,
  groupTools,
}: {
  groupTools: React.ReactNode;
  s: Pick<
    WorkspaceState,
    "busy" | "friends" | "offlineAccount" | "friendsStatus" | "error" | "results" | "session"
  >;
  query: string;
  setQuery: (value: string) => void;
  search: (query: string) => Promise<void>;
  add: (id: string) => Promise<void>;
  reloadFriends: () => Promise<void>;
  open: (id: string) => Promise<void>;
  run: (promise: Promise<unknown>) => void;
}) {
  const t = useText();
  return (
    <section className="page-content friends-page">
      <div className="glass panel">
        <p className="eyebrow">{t("friends.eyebrow")}</p>
        <h2>{t("friends.reach")}</h2>
        <p className="muted">{t("friends.exact")}</p>
        <form
          className="search"
          onSubmit={(e) => {
            e.preventDefault();
            run(search(query));
          }}
        >
          <input
            aria-label={t("friends.searchLabel")}
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            required
          />
          <button className="primary" disabled={s.busy || !s.session}>
            {s.busy ? t("friends.searching") : t("friends.search")}
          </button>
        </form>
        {!s.error && !s.busy && s.results.length === 0 && query && (
          <p className="muted">{t("friends.check")}</p>
        )}
        {s.results.map((u) => (
          <div className="person" key={u.userId}>
            <span className="avatar">{u.displayName[0]}</span>
            <div>
              <strong>{u.displayName}</strong>
              <small>@{u.username}</small>
            </div>
            <button
              disabled={!s.session || u.userId === (s.session?.userId ?? s.offlineAccount) || s.busy}
              onClick={() => run(add(u.userId))}
            >
              {t("friends.add")}
            </button>
          </div>
        ))}
      </div>
      <div className="glass panel">
        <div className="group-actions">
          <h2>{t("friends.your")} ({s.friends.length})</h2>
          <button
            disabled={!s.session || s.busy || s.friendsStatus === "loading"}
            onClick={() => run(reloadFriends())}
          >
            {t("friends.refresh")}
          </button>
          {groupTools}
        </div>
        {s.friendsStatus === "error" && (
          <p role="alert">{t(s.friends.length ? "friends.showingSaved" : "friends.failed")}</p>
        )}
        {s.friendsStatus === "loading" && <p role="status">{t("friends.loading")}</p>}
        {s.friendsStatus === "ready" && !s.friends.length && <p className="muted">{t("friends.grow")}</p>}
        {s.friends.map((f) => (
          <div className="person" key={f.friendshipId}>
            <span className="avatar">{f.user.displayName[0]}</span>
            <div>
              <strong>{f.user.displayName}</strong>
              <small>@{f.user.username}</small>
            </div>
            <button onClick={() => run(open(f.directConversationId))}>{t("chat.message")}</button>
          </div>
        ))}
      </div>
    </section>
  );
}
