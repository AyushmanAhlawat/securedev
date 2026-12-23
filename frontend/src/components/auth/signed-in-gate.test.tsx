import { afterEach, describe, expect, it } from "vitest";
import { cleanup, render, screen } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { routes } from "@/routes";
import { fakeApi, homeFor, homeProject, meFor } from "@/test/fake-api";
import type { OnboardingStep } from "@/api/session";

afterEach(cleanup);

function openAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(<RouterProvider router={router} />);
  return router;
}

const ROLES_AND_PROJECTS = {
  "/api/v1/roles": { status: 200, body: { permissions: [], roles: [] } },
  "/api/v1/projects": { status: 200, body: [] },
};

const ONBOARDING_ONLY = {
  "/api/v1/onboarding/repositories": { status: 200, body: [] },
  "/api/v1/onboarding/github/connect": { status: 200, body: { status: "NONE", expiresAt: null, githubLogin: null,
    installUrl: "https://github.com/apps/securedev/installations/new", installations: [] } },
};

describe("the signed-in gate", () => {
  it.each([
    ["CONNECT_GITHUB", "/onboarding/github", "Connect GitHub"],
    ["CHOOSE_REPOSITORIES", "/onboarding/repositories", "Choose repositories"],
    ["INVITE_TEAM", "/onboarding/invite", "Invite your team"],
  ] as [OnboardingStep, string, string][])(
    "%s: /home typed by hand opens %s and loads no project data", async (step, path, heading) => {
      const calls = fakeApi({ "/api/v1/me": { status: 200, body: meFor(step) }, ...ONBOARDING_ONLY, ...ROLES_AND_PROJECTS });
      const router = openAt("/home");
      expect(await screen.findByRole("heading", { level: 1, name: heading })).toBeTruthy();
      expect(router.state.location.pathname).toBe(path);
      // The server gates project data until GitHub and a repository exist; the invite step may list projects.
      const allowed = step === "INVITE_TEAM" ? /\/api\/v1\/(workspaces|me\/notifications)/ : /\/api\/v1\/(projects|workspaces|me\/notifications)/;
      expect(calls.some((call) => allowed.test(call))).toBe(false);
      expect(screen.queryByText("Your projects")).toBeNull();
    });

  it("a typed workspace URL is gated too", async () => {
    fakeApi({ "/api/v1/me": { status: 200, body: meFor("CONNECT_GITHUB") }, ...ONBOARDING_ONLY });
    const router = openAt("/workspace/1");
    await screen.findByRole("heading", { level: 1, name: "Connect GitHub" });
    expect(router.state.location.pathname).toBe("/onboarding/github");
  });

  it("a member of a company without GitHub sees only the 'being set up' page", async () => {
    const calls = fakeApi({ "/api/v1/me": { status: 200, body: meFor("CONNECT_GITHUB", { owner: false }) } });
    const router = openAt("/onboarding/github");
    await screen.findByRole("heading", { level: 1, name: "Your company is still being set up" });
    expect(router.state.location.pathname).toBe("/onboarding/pending");
    expect(screen.queryByRole("button", { name: /Connect GitHub/ })).toBeNull();
    expect(calls).toEqual(["GET /api/v1/me"]);
  });

  it("a finished company opens Home with only real projects, and onboarding URLs send it home", async () => {
    fakeApi({
      "/api/v1/me": { status: 200, body: meFor("DONE") },
      "/api/v1/home": { status: 200, body: homeFor({ projects: [homeProject({ name: "acme/shop" })] }) },
      "/api/v1/members": { status: 200, body: [{}, {}] },
      "/api/v1/invites": { status: 200, body: [] },
    });
    const router = openAt("/onboarding/github");
    expect(await screen.findByText("acme/shop")).toBeTruthy();
    expect(router.state.location.pathname).toBe("/home");
    expect(screen.getByText("Demo Company")).toBeTruthy();
    expect(screen.getByRole("img", { name: "Signed in as Dana Owner" }).textContent).toBe("DO");
  });

  it("signed out goes to the sign-in page", async () => {
    fakeApi({ "/api/v1/me": { status: 401, body: { status: 401, message: "Please sign in" } } });
    const router = openAt("/home");
    await screen.findByRole("heading", { level: 1 });
    expect(router.state.location.pathname).toBe("/login");
  });

  it("the server's ONBOARDING_INCOMPLETE answer is shown as an error, not as data", async () => {
    fakeApi({
      "/api/v1/me": { status: 200, body: meFor("DONE") },
      "/api/v1/home": { status: 403, body: { status: 403, error: "ONBOARDING_INCOMPLETE",
        message: "Finish setting up your company first: connect GitHub and choose a repository." } },
      "/api/v1/members": { status: 200, body: [{}, {}] },
      "/api/v1/invites": { status: 200, body: [] },
    });
    openAt("/home");
    expect(await screen.findByText(/Finish setting up your company first/)).toBeTruthy();
  });

  it("choosing a repository refreshes /me and the gate moves on", async () => {
    let step: OnboardingStep = "CHOOSE_REPOSITORIES";
    fakeApi({
      "/api/v1/me": () => ({ status: 200, body: meFor(step) }),
      "/api/v1/auth/csrf": { status: 204 },
      "GET /api/v1/onboarding/repositories": { status: 200, body: [{ installationId: 1, owner: "acme", name: "shop",
        defaultBranch: "main", privateRepository: true, connected: false }] },
      "POST /api/v1/onboarding/repositories": () => {
        step = "DONE";
        return { status: 201, body: [{ sharedProjectId: 7, githubRepoFullName: "acme/shop", defaultBranchName: "main" }] };
      },
      "/api/v1/home": { status: 200, body: homeFor({ projects: [] }) },
      "/api/v1/members": { status: 200, body: [{}, {}] },
      "/api/v1/invites": { status: 200, body: [] },
    });
    const router = openAt("/onboarding/repositories");
    (await screen.findByRole("checkbox")).click();
    (await screen.findByRole("button", { name: "Create 1 project" })).click();
    await screen.findByText("Your projects");
    expect(router.state.location.pathname).toBe("/home");
  });

  it("an install error from the server is explained on the Connect GitHub page", async () => {
    fakeApi({ "/api/v1/me": { status: 200, body: meFor("CONNECT_GITHUB") }, ...ONBOARDING_ONLY });
    openAt("/onboarding/github?error=denied");
    expect(await screen.findByText("SecureDev was not approved on GitHub, so nothing was connected.")).toBeTruthy();
  });
});
