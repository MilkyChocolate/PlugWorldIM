import { useText } from "../i18n/context.js";
import React from "react";
import type { WorkspaceState } from "../../application/ui/workspace.js";
export function ProfilePanel({
  s,
  refresh,
  disconnect,
  reconnect,
  testNotification,
  logout,
  run,
}: {
  s: Pick<WorkspaceState, "shortcutAvailable" | "profile" | "session" | "offlineAccount" | "busy">;
  refresh: () => Promise<void>;
  disconnect: () => void;
  reconnect: () => Promise<void>;
  testNotification: () => Promise<void>;
  logout: () => Promise<void>;
  run: (promise: Promise<unknown>) => void;
}) {
  const t = useText();
  return (
    <div className="glass panel">
      <h2>{t("profile.session")}</h2>
      <div className="person">
        <span className="avatar">{s.profile?.displayName[0] ?? "+"}</span>
        <div>
          <strong>{s.profile?.displayName ?? t("profile.unavailable")}</strong>
          <small>
            {s.profile ? "@" + s.profile.username : s.session ? t("profile.reconnect") : t("profile.signIn")}
          </small>
        </div>
      </div>
      <div className="button-row">
        <button disabled={s.busy || (!s.session && !s.offlineAccount)} onClick={() => run(refresh())}>
          {t("auth.refresh")}
        </button>
        <button disabled={!s.session} onClick={() => disconnect()}>
          {t("auth.offline")}
        </button>
        <button disabled={!s.session} onClick={() => run(reconnect())}>
          {t("auth.reconnect")}
        </button>
        <button onClick={() => run(testNotification())}>{t("auth.testNotification")}</button>
        <button
          className="danger"
          disabled={s.busy || (!s.session && !s.offlineAccount)}
          onClick={() => run(logout())}
        >
          {t("auth.signOut")}
        </button>
      </div>
      <p className="muted">{t(s.shortcutAvailable ? "profile.shortcut" : "profile.noShortcut")}</p>
    </div>
  );
}
