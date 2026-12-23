// The settings pages and who sees them (any of the permissions; none listed = every signed-in member).
import { appConfig } from "@/config";
import { PERMISSIONS } from "@/lib/permissions";

export const SETTINGS_PAGES = [
  { id: "profile", label: "Profile", to: appConfig.routes.settingsProfile, permissions: [] },
  { id: "company", label: "Company", to: appConfig.routes.settingsCompany, permissions: [PERMISSIONS.companySettingsManage] },
  { id: "members", label: "Members", to: appConfig.routes.settingsMembers,
    permissions: [PERMISSIONS.membersManage, PERMISSIONS.membersInvite] },
  { id: "roles", label: "Roles", to: appConfig.routes.settingsRoles,
    permissions: [PERMISSIONS.rolesManage, PERMISSIONS.membersManage, PERMISSIONS.membersInvite] },
  { id: "github", label: "GitHub", to: appConfig.routes.settingsGithub, permissions: [PERMISSIONS.githubManage] },
] as const;
