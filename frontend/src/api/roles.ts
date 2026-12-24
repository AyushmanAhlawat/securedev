import { api } from "@/api/client";

export type PermissionInfo = { key: string; scope: "COMPANY" | "PROJECT"; description: string };

export type Role = {
  role: "OWNER" | "ADMIN" | "DEVELOPER" | "VIEWER" | "CUSTOM";
  customRoleId: number | null;
  name: string;
  builtIn: boolean;
  permissions: string[];
  memberCount: number;
  /** May the signed-in member give this role to someone (no escalation). */
  grantable: boolean;
  /** Feature M: OWNER > ADMIN > DEVELOPER > VIEWER; a custom role is ranked like ADMIN, DEVELOPER or VIEWER. */
  rank: RoleRank;
};

export type RoleRank = "OWNER" | "ADMIN" | "DEVELOPER" | "VIEWER";

export type RolesOverview = { permissions: PermissionInfo[]; roles: Role[] };

/** A role as one select value: "DEVELOPER" or "CUSTOM:12". */
export function roleValue(role: { role: string; customRoleId: number | null }) {
  return role.role === "CUSTOM" ? `CUSTOM:${role.customRoleId}` : role.role;
}

export function parseRoleValue(value: string): { role: string; customRoleId: number | null } {
  const [role, id] = value.split(":");
  return { role: role!, customRoleId: id ? Number(id) : null };
}

/** Feature O3: built-in and custom roles. */
export const rolesApi = {
  list: (signal?: AbortSignal) => api.get<RolesOverview>("/api/v1/roles", signal),
  create: (name: string, permissions: string[], rank: RoleRank) => api.post<Role>("/api/v1/roles", { name, permissions, rank }),
  update: (customRoleId: number, name: string, permissions: string[], rank: RoleRank) =>
    api.put<Role>(`/api/v1/roles/${customRoleId}`, { name, permissions, rank }),
  remove: (customRoleId: number) => api.delete<void>(`/api/v1/roles/${customRoleId}`),
};
