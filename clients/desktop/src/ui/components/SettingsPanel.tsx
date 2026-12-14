import { LanguagePanel } from "./LanguagePanel.js";
import type { Locale } from "../i18n/resources.js";
import { useText } from "../i18n/context.js";
import { ProfilePanel } from "./ProfilePanel.js";
import React from "react";
import type { WorkspaceState } from "../../application/ui/workspace.js";
import type { Appearance } from "../../application/ui/native.js";
export function SettingsPanel({
  language,
  selectLanguage,
  languageStored,
  s,
  prefs,
  preferences,
  refresh,
  disconnect,
  reconnect,
  testNotification,
  logout,
  run,
}: {
  language: Locale;
  selectLanguage: (value: Locale) => Promise<void>;
  languageStored: boolean;
  s: Pick<WorkspaceState, "shortcutAvailable" | "busy" | "offlineAccount" | "profile" | "session">;
  prefs: Appearance;
  preferences: (value: Appearance) => Promise<void>;
  refresh: () => Promise<void>;
  disconnect: () => void;
  reconnect: () => Promise<void>;
  testNotification: () => Promise<void>;
  logout: () => Promise<void>;
  run: (promise: Promise<unknown>) => void;
}) {
  const t = useText();
  return (
    <section className="page-content settings">
      <div className="glass panel">
        <p className="eyebrow">{t("settings.eyebrow")}</p>
        <LanguagePanel language={language} selectLanguage={selectLanguage} languageStored={languageStored} />
        <h2>{t("settings.appearance")}</h2>
        <p className="muted">{t("settings.independent")}</p>
        <fieldset>
          <legend>{t("settings.theme")}</legend>
          <div className="theme-choices">
            {(["cold", "warm"] as const).map((theme) => (
              <button
                key={theme}
                className={prefs.theme === theme ? "theme-choice active" : "theme-choice"}
                aria-pressed={prefs.theme === theme}
                onClick={() => run(preferences({ ...prefs, theme: theme }))}
              >
                <span className={"swatch " + theme} />
                <strong>{theme === "cold" ? t("settings.cold") : t("settings.warm")}</strong>
                <small>{theme === "cold" ? t("settings.coldHint") : t("settings.warmHint")}</small>
              </button>
            ))}
          </div>
        </fieldset>
        <label>
          {t("settings.font")}
          <strong>{prefs.fontSize}px</strong>
          <input
            type="range"
            min="14"
            max="22"
            step="1"
            value={prefs.fontSize}
            onChange={(e) => run(preferences({ ...prefs, fontSize: Number(e.target.value) }))}
          />
        </label>
        <label>
          {t("settings.spacing")}
          <strong>
            {prefs.density === 0.8
              ? t("settings.compact")
              : prefs.density === 1.2
                ? t("settings.comfort")
                : t("settings.standard")}
          </strong>
          <input
            type="range"
            min="0.8"
            max="1.2"
            step="0.2"
            value={prefs.density}
            onChange={(e) => run(preferences({ ...prefs, density: Number(e.target.value) }))}
          />
        </label>
        <p className="muted">{t("settings.saved")}</p>
      </div>
      <ProfilePanel
        s={s}
        refresh={refresh}
        disconnect={disconnect}
        reconnect={reconnect}
        testNotification={testNotification}
        logout={logout}
        run={run}
      />
    </section>
  );
}
