// Render the same statements consumed by the WebView IPC, for the Rust SQLx test.
import { writeFile } from "node:fs/promises";
import { Repository } from "../build/shared/protocol-sdk/src/storage/repository.js";
import { actor, peer, members, friend, message, ack, page } from "../tests/fixture.mjs";

const batches = [];
const repo = new Repository({
  query: async (sql) => {
    if (sql !== "PRAGMA user_version") throw new Error("Unexpected query");
    return [["0"]];
  },
  transaction: async (steps) => {
    batches.push(steps);
  },
});
await repo.initialize();
await repo.localSend(message);
await repo.markFailed(message.conversationId, message.requestId);
await repo.localSend(message);
await repo.committedAck(message.requestId, ack);
await repo.userPage(page(), "0", false, { actor, friends: [friend] });
await repo.userPage(page("conversation.changed", 2), "opaque1", false, { actor, members });
const membership = page("membership.changed", 3);
membership.events[0].userId = peer;
await repo.userPage(membership, "opaque2", false, { actor, members, memberVersion: "0" });
await repo.replaceMembers(actor, members, "1");
await repo.replaceFriends(actor, [friend], "0");
await writeFile(process.argv[2], JSON.stringify(batches), { flag: "wx" });
