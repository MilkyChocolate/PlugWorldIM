import { FriendHttp, FriendFailure } from "../../../../shared/protocol-sdk/src/friend/http.js";
import { GroupHttp, GroupFailure } from "../../../../shared/protocol-sdk/src/group/http.js";
import { start } from "../../../../shared/protocol-sdk/src/group/wire.js";
import { SyncFailure } from "../../../../shared/protocol-sdk/src/sync/wire.js";
import type { UserPage, UserSnapshots } from "../../../../shared/protocol-sdk/src/storage/models.js";
import type { Session } from "../send.js";

// A notification can be the last event on its page. Never wait for the
// corresponding friend or conversation notification to finish this page.
export function snapshotLoader(
  endpoint: string,
  session: Session,
  fetcher: typeof fetch,
  transport: (error: unknown) => boolean,
) {
  const { userId, accessToken } = session;
  const friends = new FriendHttp(endpoint, userId, accessToken, fetcher, transport);
  const groups = new GroupHttp(endpoint, userId, accessToken, fetcher, transport);
  return async (page: UserPage, signal: AbortSignal): Promise<UserSnapshots> => {
    const snapshots: UserSnapshots = { actor: userId };
    const kinds = new Set(page.events.map((e) => e.kind));
    try {
      if (kinds.has("friend.changed")) snapshots.friends = await friends.list(signal);
      if (kinds.has("conversation.changed") || kinds.has("membership.changed")) {
        let after = { ...start };
        snapshots.members = [];
        for (;;) {
          if (signal.aborted) throw new SyncFailure("transport");
          const p = await groups.members(crypto.randomUUID(), signal, after);
          snapshots.members.push(...p.items);
          if (!p.hasMore) break;
          after = p.next;
        }
      }
      return snapshots;
    } catch (error) {
      if (error instanceof FriendFailure || error instanceof GroupFailure)
        throw new SyncFailure(error.kind === "rejected" ? "protocol" : error.kind, undefined, error.code);
      throw error;
    }
  };
}
