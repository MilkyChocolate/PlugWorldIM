import { LanguageContext, useText, useDisplayText } from "../i18n/context.js";
import { WindowBar } from "./WindowBar.js";
import { Navigation } from "./Navigation.js";
import { Header } from "./Header.js";
import { AuthPanel } from "./AuthPanel.js";
import { ConversationList } from "./ConversationList.js";
import { Messages } from "./Messages.js";
import { Composer } from "./Composer.js";
import { FriendsPanel } from "./FriendsPanel.js";
import { GroupDialog, GroupNotice, groupTitle } from "./GroupDialog.js";
import { SettingsPanel } from "./SettingsPanel.js";
import React, { useEffect, useRef, useState, useSyncExternalStore } from "react";
import { Workspace } from "../../application/ui/workspace.js";
import { windowControl, windowMaximized } from "../../application/ui/native.js";
const app = new Workspace();
export function Shell() {
  const s = useSyncExternalStore(app.observe, app.snapshot);
  useEffect(() => {
    document.documentElement.lang = s.language;
  }, [s.language]);
  return (
    <LanguageContext.Provider value={s.language}>
      <WorkspaceShell />
    </LanguageContext.Provider>
  );
}
function WorkspaceShell() {
  const t = useText();
  const display = useDisplayText();
  const s = useSyncExternalStore(app.observe, app.snapshot),
    [registering, setRegistering] = useState(false),
    [confirmation, setConfirmation] = useState(""),
    [registered, setRegistered] = useState(false),
    [username, setUsername] = useState(""),
    [password, setPassword] = useState(""),
    [query, setQuery] = useState(""),
    [draft, setDraft] = useState(""),
    [dialog, setDialog] = useState<{
      account: string | null;
      conversation?: string;
      select: boolean;
    } | null>(null),
    [maximized, setMaximized] = useState(false);
  useEffect(() => {
    setDialog(null);
  }, [s.session?.userId, s.offlineAccount, s.groupSuccessRevision]);
  useEffect(() => {
    setDraft("");
  }, [s.selected, s.session?.userId]);
  useEffect(() => {
    setQuery("");
    setUsername("");
    setPassword("");
    setConfirmation("");
    setRegistered(false);
  }, [s.session?.userId]);
  const [composerHeight, setComposerHeight] = useState(72),
    textarea = useRef<HTMLTextAreaElement>(null),
    resize = useRef<{ y: number; height: number } | null>(null);
  useEffect(() => {
    void app.start().catch((error) => app.report(error));
  }, []);
  useEffect(() => {
    let active = true;
    const refresh = () => {
      void windowMaximized()
        .then((value) => {
          if (active) setMaximized(value);
        })
        .catch((error) => app.report(error));
    };
    refresh();
    window.addEventListener("resize", refresh);
    return () => {
      active = false;
      window.removeEventListener("resize", refresh);
    };
  }, []);
  const add = app.add.bind(app),
    disconnect = app.disconnect.bind(app),
    login = app.login.bind(app),
    logout = app.logout.bind(app),
    open = app.open.bind(app),
    page = app.page.bind(app),
    preferences = app.preferences.bind(app),
    reconnect = app.reconnect.bind(app),
    refresh = app.refresh.bind(app),
    register = app.register.bind(app),
    restore = app.restore.bind(app),
    retry = app.retry.bind(app),
    search = app.search.bind(app),
    send = app.send.bind(app),
    testNotification = app.testNotification.bind(app);
  const prefs = s.appearance,
    friend = s.friends.find((f) => f.directConversationId === s.selected),
    group = groupTitle(s, s.selected, t("group.chat")),
    title =
      group ??
      friend?.user.displayName ??
      (s.selected ? t("chat.conversationId", { id: s.selected.slice(0, 8) }) : t("chat.your"));
  const run = (p: Promise<unknown>) => {
    void p.catch((error) => app.report(error));
  };
  const account = s.session?.userId ?? s.offlineAccount;
  const authenticated = !!account;
  const refreshGroups = (
    <button
      className="quiet"
      disabled={!s.session || s.groupBusy}
      onClick={() => run(app.refreshGroups())}
    >
      {s.groupStatus === "loading" ? t("auth.wait") : t("group.refresh")}
    </button>
  );
  const openGroup = (conversation?: string) => {
    if (!s.pendingGroup) app.dismissGroupError();
    setDialog({ account, conversation, select: !conversation });
  };
  return (
    <div
      className={"app-window " + prefs.theme}
      style={{ "--font": prefs.fontSize + "px", "--density": prefs.density } as React.CSSProperties}
    >
      <WindowBar maximized={maximized} windowControl={windowControl} run={run} />
      <div className={"workspace " + (authenticated ? "authenticated" : "anonymous")}>
        {authenticated && <Navigation s={s} page={page} />}
        <main>
          {authenticated && <Header s={s} prefs={prefs} preferences={preferences} run={run} />}
          {authenticated && s.page !== "Settings" && !dialog && (
            <GroupNotice
              s={s}
              dismiss={() => app.dismissGroupError()}
              review={() => setDialog({ account, conversation: s.pendingGroup?.conversation, select: true })}
            />
          )}
          {s.error && (
            <div className="notice" role="alert">
              <span>{display(s.error)}</span>
              {s.session && (
                <button disabled={!s.session} onClick={() => run(reconnect())}>
                  {t("auth.reconnect")}
                </button>
              )}
            </div>
          )}
          {!authenticated ? (
            <AuthPanel
              s={s}
              registering={registering}
              setRegistering={setRegistering}
              confirmation={confirmation}
              setConfirmation={setConfirmation}
              registered={registered}
              setRegistered={setRegistered}
              username={username}
              setUsername={setUsername}
              password={password}
              setPassword={setPassword}
              register={register}
              login={login}
              restore={restore}
              run={run}
            />
          ) : s.page === "Chat" ? (
            <section className="chat-layout">
              <ConversationList
                refreshGroups={refreshGroups}
                newChat={
                  <button className="quiet" onClick={() => page("Friends")}>
                    {t("chat.new")}
                  </button>
                }
                s={s}
                page={page}
                open={open}
                run={run}
              />
              <div className="chat-pane glass">
                {!s.selected ? (
                  <Messages s={s} retry={retry} run={run} />
                ) : (
                  <>
                    <div className="chat-heading">
                      <span className="avatar">{friend?.user.displayName[0] ?? "#"}</span>
                      <div className="chat-title">
                        <h2 title={title}>{title}</h2>
                        <small>{s.connection === "ready" ? t("sync.connected") : t("sync.offline")}</small>
                      </div>
                      {group && (
                        <button onClick={() => openGroup(s.selected)}>{t("group.members")}</button>
                      )}
                      <button className="quiet" disabled={!s.session} onClick={() => run(reconnect())}>
                        {t("auth.reconnect")}
                      </button>
                    </div>
                    <Messages s={s} retry={retry} run={run} />
                    <Composer
                      s={s}
                      draft={draft}
                      setDraft={setDraft}
                      send={send}
                      run={run}
                      textarea={textarea}
                      composerHeight={composerHeight}
                      setComposerHeight={setComposerHeight}
                      resize={resize}
                    />
                  </>
                )}
              </div>
            </section>
          ) : s.page === "Friends" ? (
            <>
              <FriendsPanel
                groupTools={
                  <>
                    {refreshGroups}
                    <button
                      className="primary"
                      disabled={!s.session || s.groupBusy || !!s.pendingGroup}
                      onClick={() => openGroup()}
                    >
                      {t("group.create")}
                    </button>
                  </>
                }
                s={s}
                query={query}
                setQuery={setQuery}
                search={search}
                add={add}
                reloadFriends={() => app.reloadFriends()}
                open={open}
                run={run}
              />
            </>
          ) : (
            <SettingsPanel
              selectLanguage={app.selectLanguage.bind(app)}
              language={s.language}
              languageStored={s.languageStored}
              s={s}
              prefs={prefs}
              preferences={preferences}
              refresh={refresh}
              disconnect={disconnect}
              reconnect={reconnect}
              testNotification={testNotification}
              logout={logout}
              run={run}
            />
          )}
        </main>
        {authenticated && dialog?.account === account && (
          <GroupDialog
            s={s}
            conversation={dialog.conversation}
            select={dialog.select}
            close={() => setDialog(null)}
            submit={(ids) => run(app.createGroup(ids, dialog.conversation))}
            retry={() => run(app.retryGroup())}
            abandon={() => {
              app.abandonGroup();
              setDialog(null);
            }}
          />
        )}
      </div>
    </div>
  );
}
