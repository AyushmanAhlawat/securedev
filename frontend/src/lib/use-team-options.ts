import { useCallback } from "react";
import { projectsApi, type Project } from "@/api/projects";
import { rolesApi, type RolesOverview } from "@/api/roles";
import { useApiResource } from "@/lib/use-api-resource";

export type TeamOptions = { roles: RolesOverview; projects: Project[] };

/** What an invite form needs: the roles (with what the caller may grant) and the caller's projects. */
export function useTeamOptions() {
  return useApiResource(useCallback(async (signal: AbortSignal): Promise<TeamOptions> => {
    const [roles, projects] = await Promise.all([rolesApi.list(signal), projectsApi.list(signal)]);
    return { roles, projects };
  }, []));
}
