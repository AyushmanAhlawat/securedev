import type { Me } from "@/api/session";

/** The permission keys the UI asks about (the server decides; the UI only hides what would be refused). */
export const PERMISSIONS = {
  membersInvite: "members.invite",
  membersManage: "members.manage",
  rolesManage: "roles.manage",
  githubManage: "github.manage",
  projectsCreate: "projects.create",
  projectsManage: "projects.manage",
  projectMembersManage: "project.members.manage",
} as const;

export function can(me: Me, permission: string) {
  return me.permissions.includes(permission);
}

export function canAny(me: Me, permissions: readonly string[]) {
  return permissions.some((permission) => can(me, permission));
}
