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
  const sockets = [];
  globalThis.WebSocket = class {
    sent = [];
    constructor() {
      sockets.push(this);
    }
    send(raw) {
      this.sent.push(JSON.parse(raw));
    }
    close() {
      this.closed = true;
    }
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
      case "/v1/auth/logout":
        return [204, {}, []];
      case "/v1/auth/refresh/native":
      case "/v1/auth/login": {
        const renewal = url.pathname.endsWith("/refresh/native");
        if (renewal && network.refresh) {
          const failure = await network.refresh();
          if (failure) return reply({ error: { code: failure } }, 401);
        }
        return reply({
          session: {
            userId: actor,
            sessionId: session.sessionId,
            clientType: "DESKTOP",
            sessionEpoch: 1,
            status: "ACTIVE",
          },
          tokens: {
            accessToken: renewal ? "rotated" : "test-only",
            refreshToken: "test-only",
            refreshTokenDelivery: "RESPONSE_BODY_FOR_OS_SECURE_STORAGE",
            accessTokenExpiresInSeconds: 900,
            refreshTokenExpiresInSeconds: 1800,
          },
          replacedExistingSession: false,
        });
      }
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
  return { app, create, login, network, repo, calls, sockets };
}

test("renewal keeps the open chat and its draft identity through every render without replaying sends", async (t) => {
  const { app, login, network, sockets, repo } = await desktop(t);
  network.list = async () => [friend];
  await login();
  await app.open(chat);
  const [old] = sockets;
  old.onopen();
  const lateClose = old.onclose;
  old.onmessage({
    data: JSON.stringify({
      protocolVersion: "1.0",
      type: "auth.ack",
      requestId: old.sent[0].requestId,
      payload: {
        status: "bound",
        userId: actor,
        sessionId: session.sessionId,
        sessionEpoch: 1,
        clientType: "DESKTOP",
      },
    }),
  });
  await app.sync.send.idle();
  assert.equal(await app.send("still awaiting confirmation"), true);
  const request = old.sent[1].requestId;
  assert.equal(app.state.messages[0][3], "SENDING");
  const frames = [];
  const detach = app.observe(() => frames.push(app.snapshot()));
  await app.refresh();
  detach();
  // Shell clears the draft on any change of owner or selection, even for one frame.
  assert.ok(frames.length > 0);
  for (const s of frames) {
    assert.equal(s.session?.userId, actor);
    assert.equal(s.selected, chat);
    assert.equal(s.messages[0]?.[0], request);
  }
  assert.equal(old.closed, true);
  assert.equal(app.sync.opened, chat);
  assert.equal(sockets.length, 2);
  sockets[1].onopen();
  assert.deepEqual(
    sockets[1].sent.map((f) => [f.type, f.payload.accessToken]),
    [["auth.bind", "rotated"]],
  );
  lateClose({ code: 1008, reason: "AUTH_TOKEN_EXPIRED" });
  assert.equal(app.state.busy, false);
  assert.equal(app.state.connection, "binding");
  assert.equal(app.state.messages[0][3], "FAILED");
  assert.deepEqual(app.state.messages, await repo.messages(chat));
  assert.equal(await repo.cursor(), "0");
});

test("renewal follows the latest selection and page, including a chat closed during rotation", async (t) => {
  const { app, network, login } = await desktop(t);
  network.list = async () => [friend, extra];
  await login();
  await app.open(chat);
  network.refresh = async () => {
    await app.open(extra.directConversationId);
    app.page("Settings");
  };
  await app.refresh();
  assert.equal(app.state.page, "Settings");
  assert.equal(app.state.selected, extra.directConversationId);
  assert.equal(app.sync.opened, extra.directConversationId);
  network.refresh = () => app.closeConversation();
  await app.refresh();
  assert.equal(app.state.selected, "");
  assert.equal(app.sync.opened, "");
});

test("a temporary refresh failure preserves the editor but logout defeats a late renewal", async (t) => {
  const { app, network, login, sockets } = await desktop(t);
  network.list = async () => [friend];
  await login();
  await app.open(chat);
  network.online = false;
  await app.refresh();
  assert.equal(app.state.selected, chat);
  assert.equal(app.state.session.userId, actor);
  assert.ok(app.state.error);
  network.online = true;
  const started = Promise.withResolvers(),
    release = Promise.withResolvers();
  network.refresh = () => {
    started.resolve();
    return release.promise;
  };
  const job = app.refresh();
  await started.promise;
  await app.logout();
  release.resolve();
  await job;
  assert.equal(app.state.session, null);
  assert.equal(app.state.selected, "");
  assert.deepEqual(app.state.messages, []);
  assert.equal(sockets.length, 1);
  assert.equal(sockets[0].closed, true);
});

test("a rejected refresh clears the account, history and pending group instead of carrying them over", async (t) => {
  const { app, login, network, sockets } = await desktop(t);
  network.list = async () => [friend];
  await login();
  await app.open(chat);
  await app.send("offline text");
  const pending = { requestId: id(40), targets: [peer] };
  app.state = { ...app.state, groupBusy: true, pendingGroup: pending };
  await app.refresh();
  assert.equal(app.state.pendingGroup, pending);
  assert.equal(app.state.groupStatus, "unconfirmed");
  assert.equal(app.state.messages.length, 1);
  network.refresh = () => "AUTH_SESSION_REVOKED";
  await app.refresh();
  assert.equal(app.state.session, null);
  assert.equal(app.state.selected, "");
  assert.deepEqual(app.state.messages, []);
  assert.deepEqual(app.state.friends, []);
  assert.equal(app.state.pendingGroup, null);
  assert.equal(sockets.length, 2);
  assert.ok(sockets.every((socket) => socket.closed));
});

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
