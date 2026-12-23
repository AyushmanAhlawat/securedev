import { api } from "@/api/client";

export type Profile = {
  displayName: string | null;
  email: string | null;
  githubLogin: string | null;
  authenticatorConfirmed: boolean;
  recoveryCodesLeft: number;
};

export type UserSession = {
  sessionId: string;
  signInMethod: string;
  userAgent: string | null;
  createdAt: string;
  lastSeenAt: string | null;
  current: boolean;
};

/** Settings → Profile: the signed-in member's own account. */
export const profileApi = {
  get: (signal?: AbortSignal) => api.get<Profile>("/api/v1/me/profile", signal),
  rename: (displayName: string) => api.put<Profile>("/api/v1/me/profile", { displayName }),
  changePassword: (currentPassword: string, newPassword: string) =>
    api.post<{ endedSessions: number }>("/api/v1/me/password", { currentPassword, newPassword }),
  /** The codes are shown once and never stored in the page after it is closed. */
  regenerateRecoveryCodes: (code: string) => api.post<{ recoveryCodes: string[] }>("/api/v1/me/recovery-codes", { code }),
  startGithubLink: () => api.post<{ authorizeUrl: string }>("/api/v1/me/github-link"),
  unlinkGithub: (code: string) => api.post<void>("/api/v1/me/github-unlink", { code }),
  sessions: (signal?: AbortSignal) => api.get<UserSession[]>("/api/v1/me/sessions", signal),
  endSession: (sessionId: string) => api.delete<void>(`/api/v1/me/sessions/${encodeURIComponent(sessionId)}`),
  endOtherSessions: () => api.post<{ endedSessions: number }>("/api/v1/me/sessions/end-others"),
};
