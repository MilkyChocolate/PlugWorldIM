import React, { useEffect, useRef, useState } from "react";
import type { WorkspaceState } from "../../application/ui/workspace.js";
import { useText } from "../i18n/context.js";

type GroupState = Pick<
  WorkspaceState,
  "groups" | "friends" | "friendsStatus" | "session" | "offlineAccount" | "unavailable" |
  "groupBusy" | "groupError" | "groupStatus" | "pendingGroup"
>;

export function groupTitle(
  s: Pick<GroupState, "groups" | "session" | "offlineAccount">,
  id: string,
  fallback: string,
) {
  const rows = s.groups.filter((row) => row.kind === "GROUP" && row.conversationId === id);
  if (!rows.length) return undefined;
  const actor = s.session?.userId ?? s.offlineAccount;
  const names = rows.filter(({ member }) => member.user.userId !== actor)
    .map(({ member }) => member.user.displayName || member.user.username);
  return names.slice(0, 3).join(", ") + (names.length > 3 ? " +" + (names.length - 3) : "") || fallback;
}

export function GroupNotice({ s, dismiss, review }: {
  s: Pick<GroupState, "groupError" | "groupStatus" | "pendingGroup" | "groupBusy">;
  dismiss: () => void;
  review: () => void;
}) {
  const t = useText();
  if (s.groupBusy || (!s.groupError && !s.pendingGroup)) return null;
  return (
    <div className="group-notice" role={s.groupStatus === "success" ? "status" : "alert"}>
      <span>
        {s.groupStatus === "success" && s.groupError === "group.loadFailed" && t("group.success") + " "}
        {t(s.pendingGroup ? "group.unconfirmed" : s.groupError)}
      </span>
      {s.pendingGroup ? (
        <button onClick={review}>{t("group.review")}</button>
      ) : (
        <button className="quiet" onClick={dismiss}>{t("group.close")}</button>
      )}
    </div>
  );
}

export function GroupDialog({ s, conversation, select, close, submit, retry, abandon }: {
  s: GroupState;
  conversation?: string;
  select: boolean;
  close: () => void;
  submit: (ids: string[]) => void;
  retry: () => void;
  abandon: () => void;
}) {
  const t = useText();
  const modal = useRef<HTMLDialogElement>(null);
  const [selecting, setSelecting] = useState(select);
  const pending = selecting ? s.pendingGroup : null;
  const [selected, setSelected] = useState<readonly string[]>(pending?.targets ?? []);
  const [query, setQuery] = useState("");
  useEffect(() => {
    const dialog = modal.current!;
    dialog.showModal();
    return () => dialog.close();
  }, []);

  const members = s.groups.filter((row) => row.kind === "GROUP" && row.conversationId === conversation);
  const joined = new Set(members.map(({ member }) => member.user.userId));
  const actor = s.session?.userId ?? s.offlineAccount;
  const denied = !!conversation && (!actor || !joined.has(actor) || s.unavailable.includes(conversation));
  const friends = s.friends.map((friend) => friend.user)
    .filter((user) => user.userId !== actor && !joined.has(user.userId));
  // A refresh can remove a friendship or add a member while the picker is open.
  const targets = friends.filter((user) => selected.includes(user.userId)).map((user) => user.userId);
  const filtered = friends.filter((user) =>
    (user.displayName + " @" + user.username).toLowerCase().includes(query.trim().toLowerCase()),
  );
  const action = t(conversation ? "group.invite" : "group.create");
  const blocked = !s.session || s.groupBusy || denied || !!s.pendingGroup;
  return (
    <dialog className="group-dialog" ref={modal} aria-labelledby="group-heading" onCancel={close}>
      <div className="group-actions">
        <h2 id="group-heading">{selecting ? action : t("group.members") + " (" + members.length + ")"}</h2>
        <button className="quiet" onClick={close}>{t("group.close")}</button>
      </div>
      {conversation && !denied && (
        <strong className="group-subtitle">{groupTitle(s, conversation, t("group.chat"))}</strong>
      )}
      {pending && s.groupBusy ? (
        <p role="status">{t("auth.wait")}</p>
      ) : pending ? (
        <>
          <p role="alert">{t("group.unconfirmed")}</p>
          <ul className="group-list">
            {pending.targets.map((id) => {
              const user = s.friends.find((f) => f.user.userId === id)?.user;
              return <li key={id}>{user ? user.displayName + " @" + user.username : id}</li>;
            })}
          </ul>
          <p className="muted">{t("group.abandonHint")}</p>
          <div className="group-actions">
            <button className="danger" disabled={s.groupBusy} onClick={abandon}>{t("group.abandon")}</button>
            <button className="primary" disabled={!s.session || s.groupBusy} onClick={retry}>
              {s.groupBusy ? t("auth.wait") : t("group.retry")}
            </button>
          </div>
        </>
      ) : denied ? (
        <p role="alert">{t("group.denied")}</p>
      ) : !selecting ? (
        <>
          <ul className="group-list">
            {members.map(({ member: { user, role } }) => (
              <li className="person" key={user.userId}>
                <span className="avatar" aria-hidden="true">{user.displayName[0]}</span>
                <div><strong>{user.displayName}</strong><small>@{user.username}</small></div>
                {user.userId === actor && <small>{t("group.you")}</small>}
                {role === "OWNER" && <span className="badge">{t("group.owner")}</span>}
              </li>
            ))}
          </ul>
          <button className="primary" disabled={blocked} onClick={() => setSelecting(true)}>{action}</button>
        </>
      ) : (
        <>
          <input
            type="search"
            aria-label={t("group.filter")}
            placeholder={t("group.filter")}
            value={query}
            onChange={(event) => setQuery(event.target.value)}
          />
          {s.groupError && <p role="alert">{t(s.groupError)}</p>}
          {s.friendsStatus !== "ready" ? (
            <p role="status">{t(s.friendsStatus === "loading" ? "friends.loading" : "friends.failed")}</p>
          ) : filtered.length === 0 ? (
            <p className="muted">{t(friends.length ? "group.noMatch" : "group.empty")}</p>
          ) : (
            <div className="group-list" role="group" aria-label={t("friends.your")}>
              {filtered.map((user) => {
                const checked = targets.includes(user.userId);
                return (
                  <label className="person" key={user.userId}>
                    <input
                      type="checkbox"
                      checked={checked}
                      disabled={blocked || (!checked && targets.length >= 100)}
                      onChange={() => setSelected(checked
                        ? targets.filter((id) => id !== user.userId)
                        : [...targets, user.userId])}
                    />
                    <span className="avatar" aria-hidden="true">{user.displayName[0]}</span>
                    <span><strong>{user.displayName}</strong><small>@{user.username}</small></span>
                  </label>
                );
              })}
            </div>
          )}
          <div className="group-actions">
            <span role="status">{t("group.selected", { count: targets.length })}</span>
            <button
              className="primary"
              disabled={blocked || !targets.length || s.friendsStatus !== "ready"}
              onClick={() => submit(targets)}
            >
              {s.groupBusy ? t("auth.wait") : action}
            </button>
          </div>
        </>
      )}
    </dialog>
  );
}
