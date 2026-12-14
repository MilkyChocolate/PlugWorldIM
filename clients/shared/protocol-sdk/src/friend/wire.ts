import { object, uuid, WireFailure, type ObjectValue } from "../send/wire.js";

export interface Friend {
  user: { userId: string; username: string; displayName: string };
  friendshipId: string;
  directConversationId: string;
}

export interface AddFriendResult {
  friendshipId: string;
  directConversationId: string;
  normalizedPair: { lowUserId: string; highUserId: string };
  memberUserIds: [string, string];
  created: boolean;
}

function direct(row: ObjectValue) {
  const friendshipId = uuid(row.friendshipId);
  const directConversationId = uuid(row.directConversationId);
  if (friendshipId !== directConversationId) throw new WireFailure();
  return { friendshipId, directConversationId };
}

// C collation compares UTF-8 bytes. For well-formed Unicode, code point order is equivalent.
function compareNames(a: string, b: string): number {
  const left = [...a],
    right = [...b];
  for (let i = 0; i < Math.min(left.length, right.length); i++) {
    const diff = left[i].codePointAt(0)! - right[i].codePointAt(0)!;
    if (diff) return diff;
  }
  return left.length - right.length;
}

export function friendList(value: unknown, actor?: string): Friend[] {
  const { friends } = object(value, ["friends"]);
  if (!Array.isArray(friends)) throw new WireFailure();
  const self = actor === undefined ? undefined : uuid(actor);
  const people = new Set<string>(),
    conversations = new Set<string>();
  let previous: Friend["user"] | undefined;
  return friends.map((entry) => {
    const row = object(entry, ["user", "friendshipId", "directConversationId"]);
    const user = object(row.user, ["userId", "username", "displayName"]);
    const userId = uuid(user.userId);
    const { username, displayName } = user;
    const ids = direct(row);
    if (
      typeof username !== "string" ||
      typeof displayName !== "string" ||
      userId === self ||
      people.has(userId) ||
      conversations.has(ids.directConversationId)
    )
      throw new WireFailure();
    if (
      previous &&
      (compareNames(username, previous.username) < 0 ||
        (username === previous.username && userId <= previous.userId))
    )
      throw new WireFailure();
    people.add(userId);
    conversations.add(ids.directConversationId);
    previous = { userId, username, displayName };
    return { user: previous, ...ids };
  });
}

export function addFriendResult(
  value: unknown,
  actor: string,
  target: string,
  status: number,
): AddFriendResult {
  const row = object(value, [
    "friendshipId",
    "directConversationId",
    "normalizedPair",
    "memberUserIds",
    "created",
  ]);
  const pair = object(row.normalizedPair, ["lowUserId", "highUserId"]);
  // Lowercase fixed-width UUID strings order exactly like PostgreSQL's unsigned UUID bytes.
  const [lowUserId, highUserId] = [uuid(actor), uuid(target)].sort();
  const members = row.memberUserIds;
  if (
    lowUserId === highUserId ||
    uuid(pair.lowUserId) !== lowUserId ||
    uuid(pair.highUserId) !== highUserId ||
    !Array.isArray(members) ||
    members.length !== 2 ||
    uuid(members[0]) !== lowUserId ||
    uuid(members[1]) !== highUserId ||
    (status !== 200 && status !== 201) ||
    row.created !== (status === 201)
  )
    throw new WireFailure();
  return {
    ...direct(row),
    normalizedPair: { lowUserId, highUserId },
    memberUserIds: [lowUserId, highUserId],
    created: row.created,
  };
}
