import { vi } from "vitest";
import type { Me, OnboardingStep } from "@/api/session";

/** A signed-in user as GET /api/v1/me answers; owners may manage GitHub. */
export function meFor(nextStep: OnboardingStep, { owner = true } = {}): Me {
  return {
    user: { userAccountId: 3, displayName: "Dana Owner", email: "dana@example.com", githubLogin: null },
    company: { companyId: 2, name: "Demo Company", slug: "demo-company-1" },
    role: owner ? "OWNER" : "MEMBER",
    permissions: owner ? ["github.manage", "projects.create", "members.invite"] : [],
    onboarding: {
      githubConnected: nextStep !== "CONNECT_GITHUB",
      projectCount: nextStep === "CONNECT_GITHUB" || nextStep === "CHOOSE_REPOSITORIES" ? 0 : 1,
      nextStep,
    },
  };
}

type Answer = { status: number; body?: unknown };

/** Replaces fetch: each path answers from the table (unknown paths fail the test); every call is recorded. */
export function fakeApi(answers: Record<string, Answer | (() => Answer)>) {
  const calls: string[] = [];
  vi.stubGlobal("fetch", vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const path = String(input);
    calls.push(`${init?.method ?? "GET"} ${path}`);
    const entry = answers[`${init?.method ?? "GET"} ${path}`] ?? answers[path];
    if (!entry) throw new Error(`unexpected call ${path}`);
    const { status, body } = typeof entry === "function" ? entry() : entry;
    return new Response(body === undefined ? null : JSON.stringify(body), {
      status, headers: { "Content-Type": "application/json" },
    });
  }));
  return calls;
}
