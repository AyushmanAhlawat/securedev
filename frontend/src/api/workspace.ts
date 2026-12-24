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

/** Feature T: one test run on a commit (the log only when one run is read; never the commands). */
export type TestRun = {
  runId: number;
  commitSha: string;
  cleanWorkTree: boolean;
  status: "RUNNING" | "PASSED" | "FAILED" | "TIMED_OUT" | string;
  commandCount: number;
  failedCommandNumber: number | null;
  exitCode: number | null;
  failureReason: string | null;
  missingTool: string | null;
  startedAt: string;
  finishedAt: string | null;
  durationSeconds: number;
  log: string | null;
  logTruncated: boolean;
};

/** Feature T: what the gate says about the current commit (blocked: push and pull request are refused). */
export type TestGate = {
  mode: "OFF" | "WARN" | "REQUIRED" | string;
  branchName: string;
  headSha: string;
  cleanWorkTree: boolean;
  verdict: "PASSED" | "NONE" | "RUNNING" | "FAILED" | "DIRTY_TREE" | "STALE_DEFINITION" | string;
  blocked: boolean;
  warned: boolean;
  message: string | null;
  canBypass: boolean;
};

export type TestRuns = { workspaceId: string; testsDefined: boolean; gate: TestGate; runs: TestRun[] };

export type ChangedFile = {
  path: string;
  previousPath: string | null;
  changeType: "MODIFIED" | "ADDED" | "DELETED" | "RENAMED" | "UNTRACKED" | "OTHER" | string;
};

/** A preview's state: OPEN, NOT_LISTENING, or LOCALHOST_ONLY (hint says what to change). No ticket in here. */
export type PreviewStatus = { previewId: string; port: number; state: string; hint?: string; requestCount: number };

export type Previews = {
  previewEnabled: boolean;
  containerRunning: boolean;
  previews: PreviewStatus[];
  listeningPorts: { port: number; localhostOnly: boolean }[];
};

export type PackageRequest = {
  workspaceId: string;
  githubLogin: string;
  ecosystem: string;
  packageName: string;
  packageVersion: string;
  requestCount: number;
  lastSeenAt: string;
};

/** Where the member left off (paths and positions only; never file content). */
export type OpenTabState = { path: string; line: number; column: number; scrollTop: number };
export type PanelLayout = { sidebar: "files" | "changes"; bottomTab: string; bottomHidden: boolean };
export type ViewState = { tabs: OpenTabState[]; activePath: string | null; panel: PanelLayout | null };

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
  /** Uncommitted changes. The server pauses the container for git: ask on actions and focus, never on a timer. */
  changes: (workspaceId: string, signal?: AbortSignal) => api.get<ChangedFile[]>(`${base(workspaceId)}/changes`, signal),
  diff: (workspaceId: string, path: string, signal?: AbortSignal) =>
    api.get<{ path: string; diffText: string; truncated: boolean }>(`${base(workspaceId)}/diff${pathQuery(path)}`, signal),
  discard: (workspaceId: string, paths: string[]) =>
    api.post<{ discardedFileCount: number; remainingChangeCount: number }>(`${base(workspaceId)}/changes/discard`, { paths }),
  createBranch: (workspaceId: string, name: string) =>
    api.post<{ branchName: string; baseBranchName: string }>(`${base(workspaceId)}/branches`, { name }),
  /** paths null = every change. */
  commit: (workspaceId: string, message: string, paths: string[] | null) =>
    api.post<{ commitSha: string; branchName: string }>(`${base(workspaceId)}/commits`, { message, paths }),
  /** bypassReason: only for project.tests.bypass when the test gate blocks (audited, owners are told). */
  push: (workspaceId: string, bypassReason?: string) =>
    api.post<{ branchName: string; commitSha: string }>(`${base(workspaceId)}/push`, bypassReason ? { bypassReason } : {}),
  /** Head = the current branch, base = the project's default branch. */
  openPullRequest: (workspaceId: string, title: string, body: string, bypassReason?: string) =>
    api.post<{ pullRequestNumber: number; pullRequestUrl: string; headBranchName: string; baseBranchName: string }>(
      `${base(workspaceId)}/pull-requests`, bypassReason ? { title, body, bypassReason } : { title, body }),
  testRuns: (workspaceId: string, signal?: AbortSignal) => api.get<TestRuns>(`${base(workspaceId)}/test-runs`, signal),
  testRun: (workspaceId: string, runId: number, signal?: AbortSignal) =>
    api.get<TestRun>(`${base(workspaceId)}/test-runs/${runId}`, signal),
  startTestRun: (workspaceId: string) => api.post<TestRun>(`${base(workspaceId)}/test-runs`),
  /** 409 "Commit your changes first", or a conflict with conflictingPaths (nothing changed). */
  updateFromDefaultBranch: (workspaceId: string) =>
    api.post<{ outcome: string; newHeadSha: string }>(`${base(workspaceId)}/update-from-default-branch`),
  previews: (workspaceId: string, signal?: AbortSignal) => api.get<Previews>(`${base(workspaceId)}/previews`, signal),
  /** previewUrl carries a single-use ticket: open it once in a new tab, never show or log it. */
  openPreview: (workspaceId: string, port: number) =>
    api.post<{ previewId: string; port: number; previewUrl: string }>(`${base(workspaceId)}/previews`, { port }),
  closePreview: (workspaceId: string, port: number) => api.delete<void>(`${base(workspaceId)}/previews/${port}`),
  /** The project's package downloads (audit.view); the workspace view keeps its own. */
  packageRequests: (projectId: number, signal?: AbortSignal) =>
    api.get<PackageRequest[]>(`/api/v1/projects/${projectId}/package-requests`, signal),
  viewState: (workspaceId: string, signal?: AbortSignal) => api.get<ViewState>(`${base(workspaceId)}/view-state`, signal),
  saveViewState: (workspaceId: string, viewState: ViewState) => api.put<ViewState>(`${base(workspaceId)}/view-state`, viewState),
  editorSettings: (signal?: AbortSignal) => api.get<{ autosave: boolean }>("/api/v1/me/editor-settings", signal),
  changeEditorSettings: (autosave: boolean) => api.put<{ autosave: boolean }>("/api/v1/me/editor-settings", { autosave }),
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
