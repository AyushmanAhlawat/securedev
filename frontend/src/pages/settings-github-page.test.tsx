import { afterEach, describe, expect, it } from "vitest";
import { cleanup, fireEvent, screen, waitFor } from "@testing-library/react";
import { bodyOf, fakeApi, meFor } from "@/test/fake-api";
import { openPage } from "@/test/open-page";

afterEach(cleanup);

const SETTINGS = { connected: true, manageOnGithubUrl: "https://github.com/apps/securedev/installations/new", projectCount: 2,
  disabledProjectCount: 1, installations: [{ installationId: 9, accountLogin: "acme", status: "ACTIVE",
    linkedAt: new Date().toISOString(), linkedBy: "Dana Owner" }] };
const REPOSITORIES = [
  { installationId: 9, owner: "acme", name: "payflow", privateRepository: true, projectId: 7, projectStatus: "ACTIVE" },
  { installationId: 9, owner: "acme", name: "legacy", privateRepository: false, projectId: 8, projectStatus: "APP_ACCESS_REMOVED" },
  { installationId: 9, owner: "acme", name: "new-repo", privateRepository: false, projectId: null, projectStatus: null },
];

function openGithub(me: ReturnType<typeof meFor>, extra: Record<string, unknown> = {}) {
  const calls = fakeApi({
    "/api/v1/me": { status: 200, body: me },
    "/api/v1/auth/csrf": { status: 204 },
    "GET /api/v1/settings/github": { status: 200, body: SETTINGS },
    "GET /api/v1/settings/github/repositories": { status: 200, body: REPOSITORIES },
    ...(extra as Record<string, { status: number; body?: unknown }>),
  });
  openPage("/settings/github");
  return calls;
}

describe("/settings/github", () => {
  it("an owner sees the installation, GitHub's page for repositories, and each repository's project", async () => {
    openGithub(meFor("DONE"));
    expect(await screen.findByText("acme")).toBeTruthy();
    expect(screen.getByText("2 projects, 1 disabled")).toBeTruthy();
    expect(screen.getByRole("link", { name: "Add or remove repositories on GitHub" }).getAttribute("href"))
      .toBe(SETTINGS.manageOnGithubUrl);
    expect(await screen.findByText("acme/new-repo")).toBeTruthy();
    expect(screen.getByText("access removed")).toBeTruthy();
    expect(screen.getAllByRole("link", { name: "Open" })[0].getAttribute("href")).toBe("/projects/7");
  });

  it("Check again reports what changed and reloads; a repository becomes a project", async () => {
    const calls = openGithub(meFor("DONE"), {
      "POST /api/v1/settings/github/check": { status: 200, body: { repositoryCount: 3, disabledProjects: 1, enabledProjects: 0 } },
      "POST /api/v1/onboarding/repositories": { status: 201, body: [] },
    });
    fireEvent.click(await screen.findByRole("button", { name: "Check again" }));
    expect(await screen.findByText("GitHub lists 3 repositories. 1 project(s) disabled, 0 enabled again.")).toBeTruthy();
    await waitFor(() => expect(calls.filter((call) => call === "GET /api/v1/settings/github/repositories").length).toBeGreaterThan(1));
    fireEvent.click(screen.getByRole("button", { name: "Add as project" }));
    await waitFor(() => expect(bodyOf("POST", "/api/v1/onboarding/repositories")).toEqual({ repositories: [{ owner: "acme", name: "new-repo" }] }));
  });

  it("a role with github.manage but not projects.create may check but not add projects", async () => {
    openGithub({ ...meFor("DONE"), role: "CUSTOM", roleName: "GitHub admin", permissions: ["github.manage"] });
    expect(await screen.findByText("acme/new-repo")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Check again" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Add as project" })).toBeNull();
  });

  it("a developer is told they can't, and nothing is asked of the server", async () => {
    const calls = fakeApi({
      "/api/v1/me": { status: 200, body: meFor("DONE", { owner: false }) },
      "/api/v1/auth/csrf": { status: 204 },
    });
    openPage("/settings/github");
    expect(await screen.findByText("Your role can't manage the GitHub connection.")).toBeTruthy();
    expect(calls.some((call) => call.includes("/settings/github"))).toBe(false);
  });
});
