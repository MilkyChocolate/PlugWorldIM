import { test } from "node:test";
import assert from "node:assert/strict";
import { Workspace } from "../build/desktop/src/application/ui/workspace.js";
import { actor, peer, chat, id, session, members, time, database } from "./fixture.mjs";

const group = id(6);
const rows = members.map((row, i) => ({
  ...row,
  conversationId: group,
  kind: "GROUP",
  member: { ...row.member, role: i ? "MEMBER" : "OWNER" },
}));
const snapshot = (requestId, items = rows) => [
  200,
  {
    requestId,
    items,
    hasMore: false,
    next: { afterConversationId: "", afterMemberUserId: "" },
  },
];
const success = (requestId, addedMemberUserIds = [actor, peer]) => ({
  requestId,
  conversationId: group,
  addedMemberUserIds,
  createdAt: time,
});
const rejected = (requestId, code) => ({ requestId, error: { code, message: "rejected" } });

// Exercise Workspace, nativeFetch, GroupHttp and real SQLite. Replace only the IPC boundary.
async function workspace(t, respond) {
  const app = new Workspace();
  const repo = await database(t);
  app.repository = repo;
  app.state = { ...app.state, session };
  const calls = [];
  globalThis.window = {
    __TAURI_INTERNALS__: {
      invoke: async (command, args) => {
        assert.equal(command, "native_https");
        const url = new URL(args.url);
        const body = args.body.length ? JSON.parse(Buffer.from(args.body)) : null;
        const requestId = body?.requestId ?? url.searchParams.get("requestId");
        const request = { path: url.pathname, requestId, body, method: args.method, url };
        calls.push(request);
        const [status, data] = await respond(request);
        return [
          status,
          { "cache-control": "no-store", "content-type": "application/json" },
          [...Buffer.from(JSON.stringify(data))],
        ];
      },
    },
  };
  t.after(() => {
    delete globalThis.window;
  });
  return { app, repo, calls };
}

test("lost create receipt keeps a single immutable request until replay and refresh", async (t) => {
  let lost = true;
  const { app, repo, calls } = await workspace(t, ({ requestId, method }) => {
    if (method === "GET") return snapshot(requestId);
    if (lost) {
      lost = false;
      throw "HTTPS transport unavailable";
    }
    return [201, success(requestId)];
  });
  const ids = [peer, peer];
  const writing = app.createGroup(ids);
  ids[0] = actor;
  await app.createGroup([id(7)]);
  await writing;
  assert.equal(app.state.groupStatus, "unconfirmed");
  assert.equal(app.state.groupSuccessRevision, 0);
  assert.deepEqual(app.state.pendingGroup.targets, [peer]);
  app.dismissGroupError();
  await app.createGroup([id(7)]);
  assert.equal(calls.length, 1);
  await app.retryGroup();
  assert.deepEqual(
    calls.map((c) => c.path),
    ["/v1/groups", "/v1/groups", "/v1/conversations"],
  );
  assert.deepEqual(calls[1].body, calls[0].body);
  assert.deepEqual(calls[0].body.memberUserIds, [peer]);
  assert.equal(app.state.groupSuccessRevision, 1);
  assert.equal(app.state.pendingGroup, null);
  assert.equal(app.state.groupBusy, false);
  assert.deepEqual(app.state.groups, rows);
  assert.ok(app.state.conversations.includes(group));
  assert.deepEqual(await repo.members(), rows);
  assert.equal(await repo.cursor(), "0");
});

test("empty additions succeed, but a failed follow-up read never replays the write", async (t) => {
  let fail = false;
  const { app, calls } = await workspace(t, ({ requestId, method, path }) => {
    if (method === "GET")
      return fail ? [500, rejected(requestId, "INTERNAL_SERVER_ERROR")] : snapshot(requestId);
    assert.equal(path, "/v1/groups/" + group + "/members");
    return [200, success(requestId, [])];
  });
  await app.createGroup([peer], group);
  assert.equal(app.state.groupError, "group.noChange");
  fail = true;
  await app.createGroup([id(7)], group);
  assert.equal(app.state.groupStatus, "success");
  assert.equal(app.state.groupSuccessRevision, 2);
  assert.equal(app.state.groupError, "group.loadFailed");
  assert.deepEqual(app.state.groups, rows);
  await app.retryGroup();
  assert.equal(calls.length, 4);
});

test("a confirmed invitation cannot erase a group omitted from the follow-up scan", async (t) => {
  const newcomer = id(7);
  const complete = [
    ...rows,
    { ...rows[1], member: { ...rows[1].member, user: { ...rows[1].member.user, userId: newcomer } } },
  ];
  const scans = [rows, [], complete];
  const { app, repo, calls } = await workspace(t, ({ requestId, method }) =>
    method === "GET" ? snapshot(requestId, scans.shift()) : [200, success(requestId, [newcomer])],
  );
  await app.refreshGroups();
  const version = await repo.membersVersion();
  await app.createGroup([newcomer], group);
  assert.equal(app.state.groupStatus, "success");
  assert.equal(app.state.groupError, "group.loadFailed");
  assert.equal(app.state.groupSuccessRevision, 1);
  assert.equal(app.state.pendingGroup, null);
  assert.equal(app.state.groupBusy, false);
  assert.deepEqual(app.state.groups, rows);
  assert.deepEqual(app.state.conversations, [group]);
  assert.deepEqual(await repo.members(), rows);
  assert.equal(await repo.membersVersion(), version);
  await app.retryGroup();
  await app.refreshGroups();
  assert.deepEqual(calls.map((c) => c.method), ["GET", "POST", "GET", "GET"]);
  assert.equal(app.state.groupError, "");
  assert.deepEqual(app.state.groups, complete);
  assert.deepEqual(await repo.members(), complete);
  assert.equal(await repo.cursor(), "0");
});

test("members in a different conversation cannot satisfy a confirmed group write", async (t) => {
  const { app, repo, calls } = await workspace(t, ({ requestId, method, path }) => {
    if (method === "GET") return snapshot(requestId, [...members, rows[0]]);
    return path === "/v1/groups" ? [201, success(requestId)] : [200, success(requestId, [])];
  });
  for (const target of [undefined, group]) {
    await app.createGroup([peer], target);
    assert.equal(app.state.groupStatus, "success");
    assert.equal(app.state.groupError, "group.loadFailed");
    assert.deepEqual(await repo.members(), []);
    assert.deepEqual(app.state.groups, []);
    await app.retryGroup();
  }
  assert.deepEqual(calls.map((c) => c.method), ["POST", "GET", "POST", "GET"]);
});

test("the invited member can appear on the last page of the confirmed group", async (t) => {
  const { app, repo } = await workspace(t, ({ requestId, method, url }) => {
    if (method === "POST") return [201, success(requestId)];
    if (url.searchParams.has("afterMemberUserId")) return snapshot(requestId, [rows[1]]);
    return [
      200,
      {
        requestId,
        items: [rows[0]],
        hasMore: true,
        next: { afterConversationId: group, afterMemberUserId: actor },
      },
    ];
  });
  await app.createGroup([peer]);
  assert.equal(app.state.groupError, "group.success");
  assert.deepEqual(await repo.members(), rows);
  assert.deepEqual(app.state.groups, rows);
});

test("only correlated rejections clear pending writes, abandonment does not resend", async (t) => {
  const outcomes = [
    [403, "AUTHORIZATION_DENIED"],
    [409, "GROUP_REQUEST_CONFLICT"],
    [500, "INTERNAL_SERVER_ERROR"],
    [403, "AUTHORIZATION_DENIED"],
  ];
  const { app, calls } = await workspace(t, ({ requestId }) => {
    const [status, code] = outcomes.shift();
    return [status, rejected(outcomes.length ? requestId : id(77), code)];
  });
  await app.createGroup([actor]);
  assert.equal(app.state.groupError, "group.invalid");
  for (const key of ["group.denied", "group.conflict", "group.unconfirmed"]) {
    await app.createGroup([peer], group);
    assert.equal(app.state.groupError, key);
  }
  await app.retryGroup();
  assert.equal(app.state.pendingGroup.conversation, group);
  assert.deepEqual(calls[2].body, calls[3].body);
  app.abandonGroup();
  await app.retryGroup();
  assert.equal(calls.length, 4);
  assert.equal(app.state.pendingGroup, null);
  assert.equal(app.state.groupSuccessRevision, 0);
});

test("late acknowledgments cannot cross logout or write into a new session", async (t) => {
  const gate = Promise.withResolvers();
  const started = Promise.withResolvers();
  const { app, calls, repo } = await workspace(t, async ({ requestId }) => {
    started.resolve();
    await gate.promise;
    return [201, success(requestId)];
  });
  const sending = app.createGroup([peer]);
  await started.promise;
  await app.logout();
  app.state = { ...app.state, session: { ...session, userId: peer } };
  gate.resolve();
  await sending;
  await app.retryGroup();
  assert.equal(calls.length, 1);
  assert.equal(app.state.groupSuccessRevision, 0);
  assert.equal(app.state.pendingGroup, null);
  assert.deepEqual(await repo.members(), []);
});

test("late manual read cannot overwrite a concurrent sync commit or its progress", async (t) => {
  const { app, repo } = await workspace(t, async ({ requestId }) => {
    await repo.replaceMembers(actor, rows);
    return snapshot(requestId, members);
  });
  await app.refreshGroups();
  assert.equal(app.state.groupError, "group.loadFailed");
  assert.deepEqual(await repo.members(), rows);
  assert.equal(await repo.cursor(), "0");
});

test("failed second page never publishes a partial list or erases the prior snapshot", async (t) => {
  const { app, repo, calls } = await workspace(t, ({ requestId, url }) => {
    if (url.searchParams.has("afterMemberUserId")) throw "HTTPS transport unavailable";
    return [
      200,
      {
        requestId,
        items: [members[0]],
        hasMore: true,
        next: { afterConversationId: chat, afterMemberUserId: actor },
      },
    ];
  });
  await repo.replaceMembers(actor, rows);
  app.state = { ...app.state, groups: rows };
  await app.refreshGroups();
  assert.equal(calls.length, 2);
  assert.equal(app.state.groupError, "group.loadFailed");
  assert.deepEqual(await repo.members(), rows);
  assert.deepEqual(app.state.groups, rows);
  assert.equal(await repo.cursor(), "0");
});

test("access expiry requests renewal and session revocation drops the pending operation", async (t) => {
  let refreshes = 0;
  const { app, calls } = await workspace(t, ({ requestId }) => {
    return [401, rejected(requestId, refreshes ? "AUTH_SESSION_REVOKED" : "AUTH_TOKEN_EXPIRED")];
  });
  app.refresh = async () => {
    refreshes++;
  };
  await app.createGroup([peer]);
  assert.equal(refreshes, 1);
  assert.equal(app.state.groupStatus, "unconfirmed");
  await app.retryGroup();
  assert.deepEqual(calls[0].body, calls[1].body);
  assert.equal(app.state.session, null);
  assert.equal(app.state.pendingGroup, null);
  assert.equal(app.state.error, "auth.expired");
});
