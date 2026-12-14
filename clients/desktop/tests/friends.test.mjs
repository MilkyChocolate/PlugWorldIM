import { test } from "node:test";
import assert from "node:assert/strict";
import { Workspace } from "../build/desktop/src/application/ui/workspace.js";
import { server } from "../build/desktop/src/application/ui/auth.js";
import { actor, peer, chat, id, friend, database, session } from "./fixture.mjs";

const extra = {
  user: { userId: id(8), username: "carol", displayName: "Carol" },
  friendshipId: id(9),
  directConversationId: id(9),
};

// Keep SQLite and the pointer across Workspace instances, as on a desktop restart.
async function desktop(t) {
  const repo = await database(t);
  const saved = new Map();
  const calls = [];
  const network = { online: true, list: async () => [], puts: 0 };
  const original = globalThis.WebSocket;
  globalThis.WebSocket = class {
    close() {}
  };
  const apps = [];
  const create = () => {
    const app = new Workspace();
    apps.push(app);
    return app;
  };
  const invoke = async (cmd, args) => {
    switch (cmd) {
      case "database_query":
      case "database_transaction":
        assert.equal(args.accountId, actor);
        return cmd === "database_query"
          ? repo.db.query(args.sql, args.binds)
          : repo.db.transaction(args.statements);
      case "credential_read":
        return saved.get(args.slot) ?? null;
      case "credential_remove":
        saved.delete(args.slot);
        return;
      case "credential_write":
        saved.set(args.slot, args.value);
        return;
      case "native_https":
        break;
      default:
        assert.fail(cmd);
    }
    if (!network.online) throw "HTTPS transport unavailable";
    const url = new URL(args.url);
    calls.push(url.pathname);
    const reply = (v, status = 200) => [
      status,
      { "cache-control": "no-store", "content-type": "application/json" },
      [...Buffer.from(JSON.stringify(v))],
    ];
    switch (url.pathname) {
      case "/v1/auth/login":
        return reply({
          session: {
            userId: actor,
            sessionId: session.sessionId,
            clientType: "DESKTOP",
            sessionEpoch: 1,
            status: "ACTIVE",
          },
          tokens: {
            accessToken: "test-only",
            refreshToken: "test-only",
            refreshTokenDelivery: "RESPONSE_BODY_FOR_OS_SECURE_STORAGE",
            accessTokenExpiresInSeconds: 900,
            refreshTokenExpiresInSeconds: 1800,
          },
          replacedExistingSession: false,
        });
      case "/v1/users/me":
        return reply({ user: { userId: actor, username: "amy", displayName: "Amy" } });
      case "/v1/friends":
        return reply({ friends: await network.list() });
      case "/v1/friends/" + peer:
        network.puts++;
        return reply(
          {
            friendshipId: chat,
            directConversationId: chat,
            created: true,
            normalizedPair: { lowUserId: actor, highUserId: peer },
            memberUserIds: [actor, peer],
          },
          201,
        );
      case "/v1/conversations":
        return reply({
          requestId: url.searchParams.get("requestId"),
          items: [],
          hasMore: false,
          next: { afterConversationId: "", afterMemberUserId: "" },
        });
      case "/v1/sync/user":
        return reply({}, 404);
      default:
        assert.fail(url.pathname);
    }
  };
  globalThis.window = { __TAURI_INTERNALS__: { invoke } };
  t.after(async () => {
    for (const app of apps) await app.stop();
    delete globalThis.window;
    globalThis.WebSocket = original;
  });
  const app = create();
  const login = () => app.login(server, "amy", "test-only-password");
  return { app, create, login, network, repo, calls };
}

test("login and a confirmed PUT persist friends for offline reopening without a sync route", async (t) => {
  const { app, create, login, network, repo } = await desktop(t);
  network.list = async () => (network.puts ? [friend, extra] : [extra]);
  await login();
  assert.deepEqual(await repo.friends(), [extra]);
  await app.add(peer);
  assert.equal(network.puts, 1);
  assert.deepEqual(await repo.friends(), [friend, extra]);
  assert.equal(await repo.cursor(), "0");
  await app.stop();
  network.online = false;
  const offline = create();
  await offline.restore(server);
  assert.equal(offline.state.offlineAccount, actor);
  assert.deepEqual(offline.state.friends, [friend, extra]);
  assert.ok(offline.state.conversations.includes(chat));
  await offline.open(chat);
  assert.equal(offline.state.selected, chat);
  assert.equal(await repo.cursor(), "0");
});

test("manual refresh sees incoming friends at the same cursor and preserves the saved list on failure", async (t) => {
  const { app, login, repo, network, calls } = await desktop(t);
  await login();
  network.list = async () => [friend];
  await Promise.all([app.reloadFriends(), app.reloadFriends()]);
  assert.equal(calls.filter((p) => p === "/v1/friends").length, 2);
  assert.equal(app.state.friendsStatus, "ready");
  assert.deepEqual(app.state.friends, [friend]);
  assert.ok(app.state.conversations.includes(chat));
  const version = await repo.friendsVersion();
  network.online = false;
  await app.reloadFriends();
  assert.equal(app.state.friendsStatus, "error");
  assert.deepEqual(app.state.friends, [friend]);
  assert.deepEqual(await repo.friends(), [friend]);
  assert.equal(await repo.friendsVersion(), version);
  assert.equal(await repo.cursor(), "0");
});

test("a list missing the confirmed friendship cannot erase the saved snapshot", async (t) => {
  const { app, login, repo, network } = await desktop(t);
  network.list = async () => (network.puts ? [] : [extra]);
  await login();
  await app.add(peer);
  assert.equal(app.state.friendsStatus, "error");
  assert.equal(app.state.selected, "");
  assert.deepEqual(await repo.friends(), [extra]);
  assert.deepEqual(app.state.friends, [extra]);
  network.list = async () => [friend, extra];
  await app.reloadFriends();
  assert.equal(network.puts, 1);
  assert.deepEqual(await repo.friends(), [friend, extra]);
});

test("a retired account cannot commit a late friends response or publish it to another user", async (t) => {
  const { app, login, repo, network } = await desktop(t);
  await login();
  const started = Promise.withResolvers(),
    release = Promise.withResolvers();
  network.list = () => {
    started.resolve();
    return release.promise;
  };
  const job = app.reloadFriends();
  await started.promise;
  await app.stop();
  app.state = { ...app.state, session: { ...session, userId: peer } };
  release.resolve([friend]);
  await job;
  assert.deepEqual(app.state.friends, []);
  assert.deepEqual(await repo.friends(), []);
  assert.equal(await repo.cursor(), "0");
});

test("a stale standalone GET cannot undo a sync snapshot committed in flight", async (t) => {
  const { app, login, repo, network } = await desktop(t);
  await login();
  network.list = async () => {
    await repo.replaceFriends(actor, [friend], await repo.friendsVersion());
    await app.readContacts(repo, app.generation);
    return [];
  };
  await app.reloadFriends();
  assert.deepEqual(await repo.friends(), [friend]);
  assert.deepEqual(app.state.friends, [friend]);
  assert.equal(app.state.friendsStatus, "error");
  assert.equal(await repo.cursor(), "0");
});

test("a failed login-time list fetch still displays the last committed contacts", async (t) => {
  const { app, login, network, repo } = await desktop(t);
  await repo.replaceFriends(actor, [friend], "-1");
  network.list = async () => {
    throw "HTTPS transport unavailable";
  };
  await login();
  assert.equal(app.state.friendsStatus, "error");
  assert.deepEqual(app.state.friends, [friend]);
  assert.ok(app.state.conversations.includes(chat));
  assert.deepEqual(await repo.friends(), [friend]);
  assert.equal(await repo.friendsVersion(), "0");
});
