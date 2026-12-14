import { useText } from "../i18n/context.js";
import React from "react";
import type { WorkspaceState } from "../../application/ui/workspace.js";
export function AuthPanel({
  s,
  registering,
  setRegistering,
  confirmation,
  setConfirmation,
  registered,
  setRegistered,
  username,
  setUsername,
  password,
  setPassword,
  register,
  login,
  restore,
  run,
}: {
  s: Pick<WorkspaceState, "busy" | "endpoint">;
  registering: boolean;
  setRegistering: (value: boolean) => void;
  confirmation: string;
  setConfirmation: (value: string) => void;
  registered: boolean;
  setRegistered: (value: boolean) => void;
  username: string;
  setUsername: (value: string) => void;
  password: string;
  setPassword: (value: string) => void;
  register: (user: string, password: string, confirmation: string) => Promise<boolean>;
  login: (endpoint: string, user: string, password: string) => Promise<void>;
  restore: (endpoint: string) => Promise<void>;
  run: (promise: Promise<unknown>) => void;
}) {
  const t = useText();
  return (
    <section className="login-layout">
      <div className="welcome">
        <img className="login-logo" src="logo.png" alt={t("brand.logo")} />
        <p className="eyebrow">PlugWorldIM</p>
        <h2>
          {t("auth.stayClose")}
          <br />
          {t("auth.thinkBeyond")}
        </h2>
        <p>{t("auth.description")}</p>
        <small>{s.endpoint}</small>
      </div>
      <form
        className="glass login"
        onSubmit={(e) => {
          e.preventDefault();
          if (registering) {
            run(
              register(username, password, confirmation).then((ok) => {
                if (ok) {
                  setRegistered(true);
                  setRegistering(false);
                  setPassword("");
                  setConfirmation("");
                }
              }),
            );
          } else {
            run(login(s.endpoint, username, password));
            setPassword("");
          }
        }}
      >
        <p className="eyebrow">{registering ? t("auth.join") : t("auth.welcomeBack")}</p>
        <h2>{registering ? t("auth.createTitle") : t("auth.openTitle")}</h2>
        {registered && !registering && <p role="status">{t("auth.created")}</p>}
        <label>
          {t("auth.username")}
          <input
            autoComplete="username"
            value={username}
            onChange={(e) => setUsername(e.target.value)}
            required
            minLength={registering ? 3 : undefined}
            maxLength={64}
            pattern={registering ? "[A-Za-z0-9][A-Za-z0-9._\\-]*" : undefined}
          />
        </label>
        <label>
          {t("auth.password")}
          <input
            type="password"
            autoComplete={registering ? "new-password" : "current-password"}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            required
            minLength={registering ? 12 : undefined}
            maxLength={512}
          />
        </label>
        {registering && (
          <>
            <label>
              {t("auth.confirmPassword")}
              <input
                type="password"
                autoComplete="new-password"
                value={confirmation}
                onChange={(e) => setConfirmation(e.target.value)}
                required
                maxLength={512}
              />
            </label>
            <small>{t("auth.passwordHint")}</small>
          </>
        )}
        <button
          className="primary"
          disabled={s.busy || !username || !password || (registering && !confirmation)}
        >
          {s.busy ? t("auth.wait") : registering ? t("auth.create") : t("auth.signIn")}
        </button>
        <button
          type="button"
          className="quiet"
          disabled={s.busy}
          onClick={() => {
            setRegistering(!registering);
            setPassword("");
            setConfirmation("");
            setRegistered(false);
          }}
        >
          {registering ? t("auth.existing") : t("auth.new")}
        </button>
        {!registering && (
          <button
            type="button"
            className="quiet resume"
            disabled={s.busy}
            onClick={() => run(restore(s.endpoint))}
          >
            {t("auth.resume")}
          </button>
        )}
      </form>
    </section>
  );
}
