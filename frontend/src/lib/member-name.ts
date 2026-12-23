import type { Member } from "@/api/members";

/** How a member is named in lists: their name, else GitHub login, else email. */
export function memberName(member: Member) {
  return member.displayName || member.githubLogin || member.email || `#${member.userAccountId}`;
}
