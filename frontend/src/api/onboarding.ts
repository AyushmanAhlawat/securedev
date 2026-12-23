import { api } from "@/api/client";

export type InstallationRepository = {
  installationId: number;
  owner: string;
  name: string;
  defaultBranch: string | null;
  privateRepository: boolean;
  connected: boolean;
};

/** One installation the authorized GitHub user can access; reason says why it cannot be linked. */
export type InstallationChoice = {
  installationId: number;
  accountLogin: string;
  accountType: string;
  repositorySelection: "all" | "selected" | string;
  linkable: boolean;
  reason: null | "LINKED_ELSEWHERE" | "NOT_OWNER" | "ORG_PERMISSION_NOT_ACCEPTED" | "UNSUPPORTED_ACCOUNT";
};

/** "Connect GitHub" as the server holds it (the GitHub token itself never reaches the browser). */
export type ConnectStatus = {
  status: "NONE" | "AUTHORIZING" | "READY" | "EXPIRED";
  expiresAt: string | null;
  githubLogin: string | null;
  installUrl: string;
  installations: InstallationChoice[];
};

export type RepositoryChoice = { owner: string; name: string };
export type CreatedProject = { sharedProjectId: number; githubRepoFullName: string; defaultBranchName: string };

/** Feature O4 onboarding: connect GitHub (App installation), choose repositories, invite later. */
export const onboardingApi = {
  /** Starts Connect GitHub: GitHub's authorize page for the App, with a signed 10-minute state. */
  startConnect: () => api.post<{ authorizeUrl: string }>("/api/v1/onboarding/github/connect"),
  connectStatus: (signal?: AbortSignal) => api.get<ConnectStatus>("/api/v1/onboarding/github/connect", signal),
  chooseInstallation: (installationId: number) =>
    api.post<void>(`/api/v1/onboarding/github/connect/installations/${installationId}`),
  cancelConnect: () => api.delete<void>("/api/v1/onboarding/github/connect"),
  repositories: (signal?: AbortSignal) =>
    api.get<InstallationRepository[]>("/api/v1/onboarding/repositories", signal),
  chooseRepositories: (repositories: RepositoryChoice[]) =>
    api.post<CreatedProject[]>("/api/v1/onboarding/repositories", { repositories }),
  skipInvite: () => api.post<void>("/api/v1/onboarding/invite/skip"),
};
