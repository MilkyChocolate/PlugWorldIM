import { test } from "node:test";
import assert from "node:assert/strict";
import React from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { FriendsPanel } from "../build/desktop/src/ui/components/FriendsPanel.js";
import { LanguageContext } from "../build/desktop/src/ui/i18n/context.js";
import { locales, translate } from "../build/desktop/src/ui/i18n/resources.js";
import { actor, friend, session } from "./fixture.mjs";

function panel(overrides = {}, language = "en") {
  const s = { session, friends: [friend], friendsStatus: "ready", busy: false, results: [], ...overrides };
  const groupTools = React.createElement("button", {}, translate(language, "group.refresh"));
  return renderToStaticMarkup(
    React.createElement(
      LanguageContext.Provider,
      { value: language },
      React.createElement(FriendsPanel, { s, groupTools, query: "" }),
    ),
  );
}

test("friend and group refresh actions coexist in each language", () => {
  for (const language of locales) {
    const html = panel({}, language);
    for (const key of ["friends.refresh", "group.refresh"]) {
      assert.ok(html.includes("<button>" + translate(language, key) + "</button>"));
    }
  }
});

test("a failed refresh keeps saved friends and their conversations accessible", () => {
  for (const language of locales) {
    const html = panel({ friendsStatus: "error" }, language);
    assert.ok(html.includes('<p role="alert">' + translate(language, "friends.showingSaved") + "</p>"));
    assert.ok(html.includes("@" + friend.user.username));
    assert.ok(html.includes("<button>" + translate(language, "chat.message") + "</button>"));
    assert.ok(html.includes("<button>" + translate(language, "friends.refresh") + "</button>"));
  }
});

test("offline and loading states disable refresh without hiding saved friends", () => {
  const loading = panel({ friendsStatus: "loading" });
  assert.ok(loading.includes(translate("en", "friends.loading")));
  for (const html of [loading, panel({ session: null, offlineAccount: actor })]) {
    assert.match(html, /disabled="">Refresh friends<\/button>/);
    assert.ok(html.includes("@" + friend.user.username));
    assert.ok(html.includes("<button>" + translate("en", "chat.message") + "</button>"));
  }
});

test("no saved contacts on failure is distinct from a successfully loaded empty list", () => {
  const failed = panel({ friendsStatus: "error", friends: [] });
  assert.ok(failed.includes(translate("en", "friends.failed")));
  assert.ok(!failed.includes(translate("en", "friends.showingSaved")));
  assert.ok(!failed.includes(translate("en", "friends.grow")));
  assert.ok(panel({ friends: [] }).includes(translate("en", "friends.grow")));
});
