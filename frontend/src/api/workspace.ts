import { api } from "@/api/client";

export type WorkspaceState = { workspaceId: string; sharedProjectId: number; githubRepoFullName: string; status: "CREATING" | "READY" | "FAILED" | string };

export type SyncStatus = {
  currentBranchName: string;
  defaultBranchName: string;
  commitsBehind: number;
  uncommittedChangeCount: number;
};

export type FileEntry = { name: string; type: "FILE" | "DIRECTORY"; path: string };

/** File content lives in memory only (never in browser storage). */
export type FileContent = { path: string; content: string; sizeBytes: number; lastModified: string; version: string };

/** The workspace's setup: its state, and its output ("setup command N of M" headers, never the command text). */
export type SetupLog = {
  state: "NONE" | "RUNNING" | "SUCCEEDED" | "FAILED" | "TIMED_OUT" | string;
  definitionVersion?: number;
  commandCount?: number;
  failedCommandNumber?: number;
  exitCode?: number;
  durationSeconds?: number;
  log?: string;
  logTruncated?: boolean;
  attemptNumber?: number;
};

export type AntiLeakPolicy = { copyLineLimit: number; watermarkEnabled: boolean; watermarkText: string };

const base = (workspaceId: string) => `/api/v1/workspaces/${encodeURIComponent(workspaceId)}`;
const pathQuery = (path: string) => `?path=${encodeURIComponent(path)}`;

/** The member's own workspace of a project and its files (the server checks scope, links, build files and limits). */
export const workspaceApi = {
  /** Opens (or creates) my workspace for the project: READY, or CREATING while it is prepared. */
  open: (sharedProjectId: number) => api.post<WorkspaceState>("/api/v1/workspaces", { sharedProjectId }),
  get: (workspaceId: string, signal?: AbortSignal) => api.get<WorkspaceState>(base(workspaceId), signal),
  /** Branch and how far behind; runs git on the server, so only on load and after actions. */
  syncStatus: (workspaceId: string, signal?: AbortSignal) => api.get<SyncStatus>(`${base(workspaceId)}/sync-status`, signal),
  antiLeakPolicy: (workspaceId: string, signal?: AbortSignal) =>
    api.get<AntiLeakPolicy>(`${base(workspaceId)}/anti-leak-policy`, signal),
  reportSecurityEvent: (workspaceId: string, type: "COPY_BLOCKED", count = 1) =>
    api.post<void>(`${base(workspaceId)}/security-events`, { type, count }),
  /** A one-time ticket (30 s) for the terminal WebSocket; never logged or shown. */
  terminalTicket: (workspaceId: string) => api.post<{ ticket: string; expiresInSeconds: number }>(`${base(workspaceId)}/terminal-sessions`),
  setupLog: (workspaceId: string, signal?: AbortSignal) => api.get<SetupLog>(`${base(workspaceId)}/setup-log`, signal),
  /** 409 when nothing to run or already running; 429 with Retry-After when asked too often. */
  runSetupAgain: (workspaceId: string) => api.post<SetupLog>(`${base(workspaceId)}/setup-runs`),
  list: (workspaceId: string, path: string, signal?: AbortSignal) =>
    api.get<FileEntry[]>(`${base(workspaceId)}/files${path ? pathQuery(path) : ""}`, signal),
  read: (workspaceId: string, path: string, signal?: AbortSignal) =>
    api.get<FileContent>(`${base(workspaceId)}/files/content${pathQuery(path)}`, signal),
  /** expectedVersion: the version the editor opened; the server answers 409 if the file changed meanwhile. */
  save: (workspaceId: string, path: string, content: string, expectedVersion: string | null) =>
    api.put<FileContent>(`${base(workspaceId)}/files/content${pathQuery(path)}`, { content, expectedVersion }),
  createFile: (workspaceId: string, path: string) =>
    api.post<FileContent>(`${base(workspaceId)}/files/content${pathQuery(path)}`, { content: "" }),
  createFolder: (workspaceId: string, path: string) => api.post<FileEntry>(`${base(workspaceId)}/files/folders${pathQuery(path)}`),
  rename: (workspaceId: string, from: string, to: string) =>
    api.post<FileEntry>(`${base(workspaceId)}/files/rename?from=${encodeURIComponent(from)}&to=${encodeURIComponent(to)}`),
  remove: (workspaceId: string, path: string, recursive: boolean) =>
    api.delete<{ path: string; type: string; removedEntries: number }>(
      `${base(workspaceId)}/files${pathQuery(path)}&recursive=${recursive}`),
};
