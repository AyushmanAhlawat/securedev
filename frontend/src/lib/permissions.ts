import type { Me } from "@/api/session";

/** The permission keys the UI asks about (the server decides; the UI only hides what would be refused). */
export const PERMISSIONS = {
  companySettingsManage: "company.settings.manage",
  membersInvite: "members.invite",
  membersManage: "members.manage",
  rolesManage: "roles.manage",
  githubManage: "github.manage",
  projectsCreate: "projects.create",
  projectsManage: "projects.manage",
  auditView: "audit.view",
  projectMembersManage: "project.members.manage",
  projectSettingsManage: "project.settings.manage",
  projectCodeWrite: "project.code.write",
  projectServicesConfirm: "project.services.confirm",
  projectPreviewManage: "project.preview.manage",
} as const;

export function can(me: Me, permission: string) {
  return me.permissions.includes(permission);
}

/** An empty list means "every signed-in member" (e.g. their own profile). */
export function canAny(me: Me, permissions: readonly string[]) {
  return permissions.length === 0 || permissions.some((permission) => can(me, permission));
}
