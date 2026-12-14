import { test } from "node:test";
import assert from "node:assert/strict";
import React from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { GroupDialog, GroupNotice, groupTitle } from "../build/desktop/src/ui/components/GroupDialog.js";
import { LanguageContext } from "../build/desktop/src/ui/i18n/context.js";
import { locales, translate } from "../build/desktop/src/ui/i18n/resources.js";

const [actor, alice, bob] = ["You", "Alice", "Bob"].map((displayName) => ({
  displayName,
  username: displayName.toLowerCase(),
  userId: displayName.toLowerCase(),
}));
const state = {
  session: actor,
  friends: [actor, alice, bob].map((user) => ({ user })),
  friendsStatus: "ready",
  groups: [
    { kind: "GROUP", conversationId: "team", member: { user: actor, role: "MEMBER" } },
    { kind: "GROUP", conversationId: "team", member: { user: alice, role: "OWNER" } },
    { kind: "DIRECT", conversationId: "direct", member: { user: bob } },
  ],
  unavailable: [],
  groupBusy: false,
  groupError: "",
  pendingGroup: null,
};
function render(component, s, props = {}, language = "en") {
  return renderToStaticMarkup(
    React.createElement(
      LanguageContext.Provider,
      { value: language },
      React.createElement(component, { s, ...props }),
    ),
  );
}

test("group picker skips the actor, existing members and unrelated direct conversations", () => {
  const create = render(GroupDialog, state, { select: true });
  assert.equal(create.match(/type="checkbox"/g).length, 2);
  assert.doesNotMatch(create, /@you/);
  assert.match(create, /disabled="">Create group/);
  const invite = render(GroupDialog, state, { select: true, conversation: "team" });
  assert.equal(invite.match(/type="checkbox"/g).length, 1);
  assert.match(invite, /@bob/);
  assert.doesNotMatch(invite, /@alice|@you/);
  assert.equal(groupTitle(state, "team", "Group"), "Alice");
  assert.equal(groupTitle(state, "direct", "Group"), undefined);
});

test("members can invite friends while unavailable groups hide membership and actions", () => {
  const props = { conversation: "team", select: false };
  const members = render(GroupDialog, state, props);
  assert.match(members, /@alice/);
  assert.match(members, /Owner/);
  assert.match(members, /class="primary">Invite friends/);
  const denied = render(GroupDialog, { ...state, unavailable: ["team"] }, props);
  assert.match(denied, /role="alert"/);
  assert.doesNotMatch(denied, /@alice|Invite friends/);
  const offline = render(GroupDialog, { ...state, session: null, offlineAccount: actor.userId }, props);
  assert.match(offline, /disabled="">Invite friends/);
});

test("unconfirmed retry shows the original targets without editable checkboxes in every locale", () => {
  const pendingGroup = { conversation: "team", targets: [bob.userId, "removed-friend"] };
  for (const locale of locales) {
    const pending = { ...state, pendingGroup, groupStatus: "unconfirmed", groupError: "group.unconfirmed" };
    const modal = render(GroupDialog, pending, { select: true, conversation: "team" }, locale);
    assert.match(modal, /@bob/);
    assert.match(modal, /removed-friend/);
    assert.doesNotMatch(modal, /checkbox/);
    for (const key of ["group.retry", "group.abandonHint", "group.unconfirmed"])
      assert.ok(modal.includes(translate(locale, key)));
    assert.ok(render(GroupNotice, pending, {}, locale).includes(translate(locale, "group.review")));
  }
});

test("a pending request still in flight reports progress without retry or abandonment", () => {
  const loading = {
    ...state,
    pendingGroup: { targets: [bob.userId] },
    groupStatus: "loading",
    groupBusy: true,
  };
  const modal = render(GroupDialog, loading, { select: true });
  assert.ok(modal.includes(translate("en", "auth.wait")));
  for (const key of ["group.unconfirmed", "group.retry", "group.abandon"])
    assert.ok(!modal.includes(translate("en", key)));
  assert.equal(render(GroupNotice, loading), "");
});

test("a failed refresh only confirms a write when the server has already confirmed it", () => {
  const failed = { ...state, groupError: "group.loadFailed" };
  const status = render(GroupNotice, { ...failed, groupStatus: "success" });
  assert.ok(status.includes(translate("en", "group.success")));
  assert.ok(status.includes(translate("en", "group.loadFailed")));
  const readOnly = render(GroupNotice, { ...failed, groupStatus: "idle" });
  assert.ok(!readOnly.includes(translate("en", "group.success")));
  assert.match(readOnly, /role="alert"/);
  assert.equal(render(GroupNotice, state), "");
});
