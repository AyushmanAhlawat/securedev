import { api } from "@/api/client";

export type OnboardingStep = "CONNECT_GITHUB" | "CHOOSE_REPOSITORIES" | "INVITE_TEAM" | "DONE";

/** GET /api/v1/me: who is signed in, their company, what they may do and where onboarding stands. 401 = signed out. */
export type Me = {
  user: { userAccountId: number; displayName: string | null; email: string | null; githubLogin: string | null };
  company: { companyId: number; name: string; slug: string };
  role: string;
  roleName: string;
  permissions: string[];
  onboarding: { githubConnected: boolean; projectCount: number; nextStep: OnboardingStep };
};

export const sessionApi = {
  me: (signal?: AbortSignal) => api.get<Me>("/api/v1/me", signal),
};
