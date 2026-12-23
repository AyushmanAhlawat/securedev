import { afterEach, describe, expect, it } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { routes } from "@/routes";
import { bodyOf, fakeApi, homeFor, homeProject, meFor, OWNER_PERMISSIONS } from "@/test/fake-api";

afterEach(cleanup);

const TEAM = [{ userAccountId: 1 }, { userAccountId: 4, displayName: "Tess Teammate", email: null, githubLogin: null,
  role: "DEVELOPER", customRoleId: null, roleName: "Developer", status: "ACTIVE", lastSignInAt: null, projectCount: 0, you: false }];
const ALERT = { alertId: 11, type: "ACCESS_CHANGED", severity: "WARNING", title: "Your role is now Viewer", body: null,
  link: "/home", projectId: null, createdAt: new Date().toISOString(), read: false };
const UPDATE = { id: 21, sharedProjectId: 7, type: "ANNOUNCEMENT", category: "RELEASE", title: "v2 is out", body: "Read the notes.",
  commitCount: null, totalChangedFiles: null, changedFilesInYourFolder: null, createdAt: new Date().toISOString(), read: false };

function openHome(me: ReturnType<typeof meFor>, home: Record<string, unknown>, extra: Record<string, unknown> = {}, path = "/home") {
  const calls = fakeApi({
    "/api/v1/me": { status: 200, body: me },
    "/api/v1/auth/csrf": { status: 204 },
    "GET /api/v1/home": { status: 200, body: home },
    "GET /api/v1/members": { status: 200, body: TEAM },
    "GET /api/v1/invites": { status: 200, body: [] },
    "/api/v1/me/alerts/unread-count": { status: 200, body: { unreadCount: 1 } },
    ...(extra as Record<string, { status: number; body?: unknown }>),
  });
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(<RouterProvider router={router} />);
  return { calls, router };
}

const developerMe = meFor("DONE", { owner: false });
const viewerMe = { ...meFor("DONE", { owner: false }), role: "VIEWER", roleName: "Viewer", permissions: [] };
const adminMe = { ...meFor("DONE"), role: "ADMIN", roleName: "Admin" };
const auditorMe = { ...meFor("DONE", { owner: false }), role: "CUSTOM", roleName: "Auditor", permissions: ["audit.view"] };

describe("Home per role", () => {
  it("an owner sees every project with Manage access, team activity, and the team and GitHub cards", async () => {
    openHome(meFor("DONE"), homeFor({
      projects: [homeProject({ canManageAccess: true, memberCount: 3, unreadUpdates: 1 }),
        homeProject({ projectId: 8, name: "acme/docs", canManageAccess: true, memberCount: 2 })],
      updates: [UPDATE], unreadUpdates: 1,
      myActivity: [{ type: "PULL_REQUEST_OPENED", projectId: 8, projectName: "acme/docs", actorName: null, occurredAt: new Date().toISOString() }],
      teamActivity: [{ type: "COMMIT_CREATED", projectId: 7, projectName: "acme/payflow", actorName: "Tess Teammate", occurredAt: new Date().toISOString() }],
      admin: { memberCount: 5, pendingInvites: 2, githubConnected: true, projectCount: 2 },
    }));
    expect((await screen.findAllByText("acme/docs")).length).toBeGreaterThan(0);
    expect(screen.getAllByRole("button", { name: "Manage access" })).toHaveLength(2);
    expect(screen.getByText(/no workspace · 3 members/)).toBeTruthy();
    expect(screen.getByText("v2 is out")).toBeTruthy();
    expect(screen.getByText("Release")).toBeTruthy();
    expect(screen.getByText("5 members")).toBeTruthy();
    expect(screen.getByText("2 invites pending")).toBeTruthy();
    expect(screen.getByText("Connected")).toBeTruthy();
    fireEvent.click(screen.getByRole("tab", { name: "Team" }));
    expect(screen.getByText("Tess Teammate")).toBeTruthy();
  });

  it("an admin who is in no project sees them marked 'not a member' and may manage their access", async () => {
    openHome(adminMe, homeFor({
      projects: [homeProject({ member: false, myRole: null, canManageAccess: true, memberCount: 3 })],
      teamActivity: [], admin: { memberCount: 5, pendingInvites: 0, githubConnected: true, projectCount: 1 },
    }));
    expect(await screen.findByText("not a member")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Manage access" })).toBeTruthy();
  });

  it("a developer sees their folder, workspace state and resume card; no admin cards, no team tab, no Manage access", async () => {
    const { calls } = openHome(developerMe, homeFor({
      resume: { workspaceId: "ws-1", projectId: 7, projectName: "acme/payflow", workspaceStatus: "RUNNING", lastActiveAt: new Date().toISOString() },
      projects: [homeProject({ myRole: "MEMBER", folder: "src", workspaceId: "ws-1", workspaceStatus: "RUNNING", commitsBehind: 2 })],
      myActivity: [{ type: "COMMIT_CREATED", projectId: 7, projectName: "acme/payflow", actorName: null, occurredAt: new Date().toISOString() }],
    }));
    expect(await screen.findByRole("region", { name: "Resume where you left off" })).toBeTruthy();
    expect(screen.getByText("src")).toBeTruthy();
    expect(screen.getByText(/running · 2 commits behind/)).toBeTruthy();
    expect(screen.getByText("committed")).toBeTruthy();
    expect(screen.queryByRole("tab", { name: "Team" })).toBeNull();
    expect(screen.queryByText("Team")).toBeNull();
    expect(screen.queryByRole("button", { name: "Manage access" })).toBeNull();
    expect(calls).not.toContain("GET /api/v1/members"); // nothing a developer may not see is even asked for
  });

  it("a viewer's project is marked read-only and their empty sections explain themselves", async () => {
    openHome(viewerMe, homeFor({ projects: [homeProject({ myRole: "MEMBER", readOnly: true })] }));
    expect(await screen.findByText("read-only")).toBeTruthy();
    expect(screen.getByText(/Nothing yet. Your commits/)).toBeTruthy();
    expect(screen.getByText("No updates from your projects yet.")).toBeTruthy();
  });

  it("a custom auditor gets the team tab but no admin cards", async () => {
    openHome(auditorMe, homeFor({ teamActivity: [] }));
    expect(await screen.findByRole("tab", { name: "Team" })).toBeTruthy();
    expect(screen.queryByText("Manage members")).toBeNull();
  });

  it("no projects: the empty state says what to do for each kind of member", async () => {
    openHome(meFor("DONE"), homeFor({ projects: [] }));
    expect(await screen.findByText("Connect a repository to create your first project.")).toBeTruthy();
    cleanup();
    openHome(viewerMe, homeFor({ projects: [] }));
    expect(await screen.findByText("When someone gives you access to a project, it appears here.")).toBeTruthy();
  });
});

describe("updates and alerts", () => {
  it("marks updates read up to the newest and reloads", async () => {
    const { calls } = openHome(developerMe, homeFor({ updates: [UPDATE], unreadUpdates: 1 }),
      { "POST /api/v1/me/notifications/read": { status: 200, body: { unreadCount: 0 } } });
    fireEvent.click(await screen.findByRole("button", { name: "Mark all read" }));
    await waitFor(() => expect(calls.filter((call) => call === "GET /api/v1/home")).toHaveLength(2));
    expect(bodyOf("POST", "/api/v1/me/notifications/read")).toEqual({ upToId: 21 });
  });

  it("the alerts tab lists alerts and marks one read", async () => {
    const { calls } = openHome(developerMe, homeFor({ unreadAlerts: 1 }), {
      "GET /api/v1/me/alerts?limit=10": { status: 200, body: { items: [ALERT], nextBeforeId: null } },
      "POST /api/v1/me/alerts/11/read": { status: 200, body: { unreadCount: 0 } },
    });
    fireEvent.click(await screen.findByRole("tab", { name: /Alerts/ }));
    expect(await screen.findByText("Your role is now Viewer")).toBeTruthy();
    expect(screen.getByRole("link", { name: "Your role is now Viewer" }).getAttribute("href")).toBe("/home");
    fireEvent.click(screen.getByRole("button", { name: "Mark read" }));
    await waitFor(() => expect(calls).toContain("POST /api/v1/me/alerts/11/read"));
    await waitFor(() => expect(screen.queryByRole("button", { name: "Mark read" })).toBeNull());
  });

  it("the bell shows the unread count and the latest alerts, with a way to all of them", async () => {
    openHome(developerMe, homeFor(), {
      "GET /api/v1/me/alerts?limit=5": { status: 200, body: { items: [ALERT], nextBeforeId: null } },
    });
    const bell = await screen.findByRole("button", { name: "Alerts, 1 unread" });
    fireEvent.click(bell);
    const dropdown = await screen.findByRole("dialog", { name: "Alerts" });
    expect(await within(dropdown).findByText("Your role is now Viewer")).toBeTruthy();
    expect(within(dropdown).getByRole("link", { name: "See all alerts" }).getAttribute("href")).toBe("/alerts");
  });

  it("/alerts filters by severity and unread, pages back and marks all read", async () => {
    const { calls } = openHome(developerMe, homeFor(), {
      "GET /api/v1/me/alerts?limit=30": { status: 200, body: { items: [ALERT], nextBeforeId: 11 } },
      "GET /api/v1/me/alerts?beforeId=11&limit=30": { status: 200, body: { items: [{ ...ALERT, alertId: 9, title: "Older" }], nextBeforeId: null } },
      "GET /api/v1/me/alerts?limit=30&severity=CRITICAL": { status: 200, body: { items: [], nextBeforeId: null } },
      "GET /api/v1/me/alerts?limit=30&unreadOnly=true&severity=CRITICAL": { status: 200, body: { items: [], nextBeforeId: null } },
      "POST /api/v1/me/alerts/read-all": { status: 200, body: { unreadCount: 0 } },
    }, "/alerts");
    expect(await screen.findByText("Your role is now Viewer")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Load more" }));
    expect(await screen.findByText("Older")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Mark all read" }));
    await waitFor(() => expect(calls).toContain("POST /api/v1/me/alerts/read-all"));
    fireEvent.change(screen.getByLabelText("Severity"), { target: { value: "CRITICAL" } });
    expect(await screen.findByText("No alerts match.")).toBeTruthy();
    fireEvent.click(screen.getByLabelText("Unread only"));
    await waitFor(() => expect(calls).toContain("GET /api/v1/me/alerts?limit=30&unreadOnly=true&severity=CRITICAL"));
  });
});

describe("Manage access from Home", () => {
  it("lists who has access, adds a teammate, explains a refused folder change and removes after confirming", async () => {
    const { calls } = openHome({ ...meFor("DONE"), permissions: [...OWNER_PERMISSIONS] },
      homeFor({ projects: [homeProject({ canManageAccess: true, memberCount: 2 })] }), {
        "GET /api/v1/projects/7/members": { status: 200, body: [
          { projectMemberId: 1, userAccountId: 1, githubLogin: null, displayName: "Dana Owner", projectMemberRole: "OWNER", sharedFolderPath: null, createdAt: "" },
          { projectMemberId: 2, userAccountId: 5, githubLogin: "sdu1", displayName: null, projectMemberRole: "MEMBER", sharedFolderPath: "src", createdAt: "" }] },
        "POST /api/v1/projects/7/members": { status: 201, body: {} },
        "PUT /api/v1/projects/7/members/2": { status: 409, body: { status: 409, message: "They already have a workspace with the current access. Remove their access and add it again with the new folder (their workspace is deleted)." } },
        "DELETE /api/v1/projects/7/members/2": { status: 204 },
        "GET /api/v1/roles": { status: 200, body: { permissions: [], roles: [] } },
        "GET /api/v1/projects": { status: 200, body: [] },
      });
    fireEvent.click(await screen.findByRole("button", { name: "Manage access" }));
    const dialog = await screen.findByRole("dialog", { name: "Access to acme/payflow" });
    expect(await within(dialog).findByText("sdu1")).toBeTruthy();
    fireEvent.change(within(dialog).getByLabelText("Teammate"), { target: { value: "4" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Add" }));
    await waitFor(() => expect(calls).toContain("POST /api/v1/projects/7/members"));
    await within(dialog).findByText("sdu1");
    fireEvent.change(await within(dialog).findByLabelText("Folder for sdu1"), { target: { value: "lib" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Save" }));
    expect(await within(dialog).findByText(/Remove their access and add it again/)).toBeTruthy();
    fireEvent.click(within(dialog).getByRole("button", { name: "Remove" }));
    fireEvent.click(within(await screen.findByRole("dialog", { name: "Remove sdu1 from this project?" })).getByRole("button", { name: "Remove" }));
    await waitFor(() => expect(calls).toEqual(expect.arrayContaining(["POST /api/v1/projects/7/members",
      "PUT /api/v1/projects/7/members/2", "DELETE /api/v1/projects/7/members/2"])));
  });
});
