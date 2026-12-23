import { api } from "@/api/client";

export type GithubSettings = {
  connected: boolean;
  installations: { installationId: number; accountLogin: string; status: string; linkedAt: string; linkedBy: string | null }[];
  /** GitHub's page where the App's account and repositories are chosen. */
  manageOnGithubUrl: string | null;
  projectCount: number;
  disabledProjectCount: number;
};

export type SettingsRepository = {
  installationId: number;
  owner: string;
  name: string;
  privateRepository: boolean;
  projectId: number | null;
  projectStatus: string | null;
};

/** Settings → GitHub (github.manage). Reconnect uses the Connect GitHub endpoints (api/onboarding). */
export const githubSettingsApi = {
  get: (signal?: AbortSignal) => api.get<GithubSettings>("/api/v1/settings/github", signal),
  repositories: (signal?: AbortSignal) => api.get<SettingsRepository[]>("/api/v1/settings/github/repositories", signal),
  checkAgain: () => api.post<{ repositoryCount: number; disabledProjects: number; enabledProjects: number }>(
    "/api/v1/settings/github/check"),
};
