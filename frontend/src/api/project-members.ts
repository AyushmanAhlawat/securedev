import { api } from "@/api/client";

export type ProjectMember = {
  projectMemberId: number;
  userAccountId: number;
  githubLogin: string | null;
  displayName: string | null;
  projectMemberRole: "OWNER" | "MEMBER";
  /** null = the whole project. */
  sharedFolderPath: string | null;
  createdAt: string;
};

/** Who can access one project (needs project.members.manage there). */
export const projectMembersApi = {
  list: (projectId: number, signal?: AbortSignal) =>
    api.get<ProjectMember[]>(`/api/v1/projects/${projectId}/members`, signal),
  add: (projectId: number, userAccountId: number, sharedFolderPath: string | null) =>
    api.post<ProjectMember>(`/api/v1/projects/${projectId}/members`, { userAccountId, sharedFolderPath }),
  changeFolder: (projectId: number, projectMemberId: number, sharedFolderPath: string | null) =>
    api.put<ProjectMember>(`/api/v1/projects/${projectId}/members/${projectMemberId}`, { sharedFolderPath }),
  remove: (projectId: number, projectMemberId: number) =>
    api.delete<void>(`/api/v1/projects/${projectId}/members/${projectMemberId}`),
};
