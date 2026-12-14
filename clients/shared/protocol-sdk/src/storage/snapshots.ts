import { friendList } from "../friend/wire.js";
import { row, type MemberRow } from "../group/wire.js";
import { uuid, WireFailure } from "../send/wire.js";
import type { UserPage, UserSnapshots } from "./models.js";

// Validate after the final page. A conversation can span multiple member pages.
export function memberList(entries: unknown, actor: string): MemberRow[] {
  actor = uuid(actor);
  if (!Array.isArray(entries)) throw new WireFailure();
  const members = entries.map(row);
  let first: MemberRow | undefined,
    previous = "",
    count = 0,
    includesActor = false;
  function checkConversation() {
    if (first && (!includesActor || (first.kind === "DIRECT" && count !== 2))) throw new WireFailure();
  }
  for (const current of members) {
    const userId = current.member.user.userId;
    const key = current.conversationId + userId;
    if (key <= previous) throw new WireFailure();
    previous = key;
    if (current.conversationId !== first?.conversationId) {
      checkConversation();
      first = current;
      count = 0;
      includesActor = false;
    } else if (
      first.kind !== current.kind ||
      first.createdBy !== current.createdBy ||
      first.createdAt !== current.createdAt
    ) {
      throw new WireFailure();
    }
    count++;
    if (userId === actor) includesActor = true;
  }
  checkConversation();
  return members;
}

export function validatedSnapshots(page: UserPage, snapshots?: UserSnapshots): UserSnapshots {
  if (!snapshots) throw new WireFailure();
  const actor = uuid(snapshots.actor);
  const result: UserSnapshots = { actor };
  const requiredFriends = new Set<string>(),
    requiredConversations = new Set<string>(),
    requiredMembers = new Set<string>();
  for (const event of page.events) {
    if (event.kind === "friend.changed") requiredFriends.add(event.subjectId);
    else if (event.kind === "conversation.changed") requiredConversations.add(event.subjectId);
    else if (event.kind === "membership.changed") {
      if (uuid(event.userId) !== event.userId) throw new WireFailure();
      requiredConversations.add(event.subjectId);
      requiredMembers.add(event.subjectId + event.userId);
    } else throw new WireFailure();
  }
  if (requiredFriends.size) {
    result.friends = friendList({ friends: snapshots.friends }, actor);
    result.friendVersion = snapshots.friendVersion;
    for (const friend of result.friends) requiredFriends.delete(friend.directConversationId);
    if (requiredFriends.size) throw new WireFailure();
  }
  if (requiredConversations.size) {
    result.members = memberList(snapshots.members, actor);
    result.memberVersion = snapshots.memberVersion;
    for (const member of result.members) {
      requiredConversations.delete(member.conversationId);
      requiredMembers.delete(member.conversationId + member.member.user.userId);
    }
    // #14 has no specified tombstone for lost visibility. Missing data cannot
    // authorize deletion or advance the user cursor.
    if (requiredConversations.size || requiredMembers.size) throw new WireFailure();
  }
  if (result.friends && result.members) {
    const direct = new Map(
      result.members
        .filter((m) => m.kind === "DIRECT" && m.member.user.userId !== actor)
        .map((m) => [m.conversationId, m.member.user.userId]),
    );
    for (const friend of result.friends) {
      if (direct.get(friend.directConversationId) !== friend.user.userId) throw new WireFailure();
    }
  }
  return result;
}
