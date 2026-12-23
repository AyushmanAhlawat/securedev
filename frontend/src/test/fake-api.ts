import { vi } from "vitest";
import type { Me, OnboardingStep } from "@/api/session";

/** Every permission (an OWNER's). */
export const OWNER_PERMISSIONS = ["audit.view", "company.settings.manage", "github.manage", "members.invite",
  "members.manage", "project.code.write", "project.members.manage", "project.preview.manage", "project.services.confirm",
  "project.settings.manage", "projects.create", "projects.manage", "roles.manage"] as const;

/** A signed-in user as GET /api/v1/me answers; owners hold every permission, others are developers. */
export function meFor(nextStep: OnboardingStep, { owner = true } = {}): Me {
  return {
    user: { userAccountId: 3, displayName: "Dana Owner", email: "dana@example.com", githubLogin: null },
    company: { companyId: 2, name: "Demo Company", slug: "demo-company-1" },
    role: owner ? "OWNER" : "DEVELOPER",
    roleName: owner ? "Owner" : "Developer",
    permissions: owner ? [...OWNER_PERMISSIONS] : ["project.code.write"],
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

/** Roles as GET /api/v1/roles answers for an owner (everything grantable) or a limited inviter. */
export function rolesFor({ ownerView = true } = {}) {
  const role = (r: string, name: string, permissions: string[], grantable: boolean, customRoleId: number | null = null) =>
    ({ role: r, customRoleId, name, builtIn: r !== "CUSTOM", permissions, memberCount: 1, grantable });
  return {
    permissions: [
      { key: "members.invite", scope: "COMPANY", description: "Invite people to the company" },
      { key: "github.manage", scope: "COMPANY", description: "Connect GitHub for the company" },
      { key: "project.code.write", scope: "PROJECT", description: "Change code" },
    ],
    roles: [
      role("OWNER", "Owner", [...OWNER_PERMISSIONS], ownerView),
      role("ADMIN", "Admin", [...OWNER_PERMISSIONS], ownerView),
      role("DEVELOPER", "Developer", ["project.code.write"], true),
      role("VIEWER", "Viewer", [], true),
      role("CUSTOM", "Recruiter", ["members.invite"], true, 5),
    ],
  };
}

export const PROJECT_PAYFLOW = { sharedProjectId: 7, githubRepoFullName: "acme/payflow", defaultBranchName: "main",
  myProjectMemberRole: "OWNER", mySharedFolderPath: null, sharedProjectStatus: "ACTIVE" };

/** The JSON body a recorded fetch call sent (fakeApi records only "METHOD path"). */
export function bodyOf(method: string, path: string) {
  const calls = (fetch as unknown as { mock: { calls: [string, RequestInit?][] } }).mock.calls;
  const call = [...calls].reverse().find(([input, init]) => String(input) === path && (init?.method ?? "GET") === method);
  return call?.[1]?.body ? JSON.parse(String(call[1].body)) : undefined;
}
