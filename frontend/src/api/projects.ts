import { api } from "@/api/client";

/** GET /api/v1/projects: the projects shared with the signed-in user, from their point of view. */
export type Project = {
  sharedProjectId: number;
  githubRepoFullName: string;
  defaultBranchName: string;
  myProjectMemberRole: "OWNER" | "MEMBER";
  /** null = the whole project; otherwise the only folder this user may see. */
  mySharedFolderPath: string | null;
  sharedProjectStatus: string;
};

export const projectsApi = {
  list: (signal?: AbortSignal) => api.get<Project[]>("/api/v1/projects", signal),
};
