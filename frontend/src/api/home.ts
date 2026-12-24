import { api } from "@/api/client";
import type { Project } from "@/api/projects";

export type WorkspaceStatus = "NONE" | "PREPARING" | "READY" | "RUNNING" | "STOPPED" | "FAILED";

export type HomeProject = {
  projectId: number;
  name: string;
  defaultBranch: string;
  status: string;
  /** false only for people who manage every project, looking at one they are not in. */
  member: boolean;
  myRole: "OWNER" | "MEMBER" | null;
  /** null = whole project. */
  folder: string | null;
  readOnly: boolean;
  workspaceId: string | null;
  workspaceStatus: WorkspaceStatus;
  commitsBehind: number | null;
  /** Feature T: my workspace's newest test run (RUNNING, PASSED, FAILED, TIMED_OUT); null: none. */
  lastTestStatus: string | null;
  unreadUpdates: number;
  memberCount: number | null;
  canManageAccess: boolean;
};

export type UpdateItem = {
  id: number;
  sharedProjectId: number;
  type: "MAIN_UPDATED" | "ANNOUNCEMENT";
  category: "BREAKING" | "RELEASE" | "NOTICE" | null;
  title: string;
  body: string | null;
  commitCount: number | null;
  totalChangedFiles: number | null;
  changedFilesInYourFolder: number | null;
  createdAt: string;
  read: boolean;
};

export type ActivityItem = { type: string; projectId: number | null; projectName: string | null; actorName: string | null; occurredAt: string };

export type Home = {
  resume: { workspaceId: string; projectId: number; projectName: string; workspaceStatus: WorkspaceStatus; lastActiveAt: string } | null;
  projects: HomeProject[];
  updates: UpdateItem[];
  unreadUpdates: number;
  unreadAlerts: number;
  myActivity: ActivityItem[];
  /** Only for people with audit.view. */
  teamActivity: ActivityItem[] | null;
  /** Only for people with members.manage. */
  admin: { memberCount: number; pendingInvites: number; githubConnected: boolean; projectCount: number } | null;
};

/** Home dashboard: one call, already filtered by the server for the signed-in member. */
export const homeApi = {
  get: (signal?: AbortSignal) => api.get<Home>("/api/v1/home", signal),
  /** Updates (default-branch changes and announcements) read up to this id. */
  markUpdatesRead: (upToId: number) => api.post<{ unreadCount: number }>("/api/v1/me/notifications/read", { upToId }),
};

/** What the project access dialog needs from a Home project row. */
export function toProject(project: HomeProject): Project {
  return { sharedProjectId: project.projectId, githubRepoFullName: project.name, defaultBranchName: project.defaultBranch,
    myProjectMemberRole: project.myRole ?? "MEMBER", mySharedFolderPath: project.folder, sharedProjectStatus: project.status };
}
