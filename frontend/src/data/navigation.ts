// The settings pages and who sees them (any of the permissions).
import { appConfig } from "@/config";
import { PERMISSIONS } from "@/lib/permissions";

export const SETTINGS_PAGES = [
  { id: "members", label: "Members", to: appConfig.routes.settingsMembers,
    permissions: [PERMISSIONS.membersManage, PERMISSIONS.membersInvite] },
  { id: "roles", label: "Roles", to: appConfig.routes.settingsRoles,
    permissions: [PERMISSIONS.rolesManage, PERMISSIONS.membersManage, PERMISSIONS.membersInvite] },
] as const;
