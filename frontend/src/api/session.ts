import { api } from "@/api/client";

/** GET /api/v1/users/me (exists today): who is signed in. 401 = not signed in. */
export type CurrentUser = { userAccountId: number; githubLogin: string | null; displayName: string | null };

export const sessionApi = {
  me: (signal?: AbortSignal) => api.get<CurrentUser>("/api/v1/users/me", signal),
};
