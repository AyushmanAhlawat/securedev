import { afterEach, describe, expect, it } from "vitest";
import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { bodyOf, fakeApi, homeProject, meFor, OWNER_PERMISSIONS } from "@/test/fake-api";
import { openPage } from "@/test/open-page";

afterEach(cleanup);

const ALL_PROJECT = ["audit.view", "project.code.write", "project.members.manage", "project.preview.manage",
  "project.services.confirm", "project.settings.manage"];

function openProject(me: ReturnType<typeof meFor>, project: Record<string, unknown>, permissions: string[],
                     extra: Record<string, unknown> = {}, path = "/projects/7") {
  const calls = fakeApi({
    "/api/v1/me": { status: 200, body: me },
    "/api/v1/auth/csrf": { status: 204 },
    "GET /api/v1/projects/7/overview": { status: 200, body: { project: homeProject(project), permissions } },
    ...(extra as Record<string, { status: number; body?: unknown }>),
  });
  openPage(path);
  return calls;
}

const tabNames = () => screen.getAllByRole("tab").map((tab) => tab.textContent);

describe("/projects/:id per role", () => {
  it("an owner gets every section", async () => {
    openProject(meFor("DONE"), { memberCount: 3, canManageAccess: true, workspaceStatus: "RUNNING", commitsBehind: 2 }, ALL_PROJECT);
    expect(await screen.findByRole("heading", { level: 1, name: "acme/payflow" })).toBeTruthy();
    expect(tabNames()).toEqual(["Overview", "Members & folders", "Build files", "Toolchains", "Services", "App preview",
      "Announcements", "Audit log"]);
    expect(screen.getByText("2 commits behind")).toBeTruthy();
    expect(screen.getByText("3 members")).toBeTruthy();
    expect(screen.getByRole("link", { name: "Open workspace" }).getAttribute("href")).toBe("/workspace/7");
  });

  it("a developer with a folder sees the member sections read-only, not access or the audit log", async () => {
    openProject(meFor("DONE", { owner: false }), { myRole: "MEMBER", folder: "src" }, ["project.code.write"], {
      "GET /api/v1/projects/7/build-files": { status: 200, body: { sharedProjectId: 7, fileNames: ["package.json"], updatedAt: null } },
      "GET /api/v1/projects/7/announcements": { status: 200, body: [] },
    });
    expect(await screen.findByText("Member · Folder src")).toBeTruthy();
    expect(tabNames()).toEqual(["Overview", "Build files", "Toolchains", "Services", "App preview", "Announcements"]);
    fireEvent.click(screen.getByRole("tab", { name: "Build files" }));
    expect(await screen.findByText("package.json")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Save build files" })).toBeNull();
    fireEvent.click(screen.getByRole("tab", { name: "Announcements" }));
    expect(await screen.findByText("No announcements yet.")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Post announcement" })).toBeNull();
  });

  it("a viewer is told the project is read-only", async () => {
    openProject({ ...meFor("DONE", { owner: false }), role: "VIEWER", permissions: [] }, { myRole: "MEMBER", readOnly: true }, []);
    expect(await screen.findByText("Your role can view this project but not change it.")).toBeTruthy();
    expect(tabNames()).not.toContain("Audit log");
  });

  it("an admin who is not a member sees the overview and access only, and no workspace button", async () => {
    const calls = openProject({ ...meFor("DONE"), role: "ADMIN", roleName: "Admin" },
      { member: false, myRole: null, canManageAccess: true, memberCount: 2 }, ALL_PROJECT);
    expect(await screen.findByText(/You're not a member of this project/)).toBeTruthy();
    expect(tabNames()).toEqual(["Overview", "Members & folders"]);
    expect(screen.queryByRole("link", { name: "Open workspace" })).toBeNull();
    expect(calls.some((call) => call.includes("/build-files") || call.includes("/audit-events"))).toBe(false);
  });

  it("a custom auditor gets the audit log; a section they may not see falls back to the overview", async () => {
    openProject({ ...meFor("DONE", { owner: false }), role: "CUSTOM", permissions: ["audit.view"] }, { myRole: "MEMBER", readOnly: true },
      ["audit.view"], {
        "GET /api/v1/projects/7/audit-events?limit=50": { status: 200, body: [{ auditEventId: 1, auditEventType: "COMMIT_CREATED",
          actorUserAccountId: 5, auditTargetDescription: "branch feature/x", occurredAt: new Date().toISOString() }] },
      }, "/projects/7?section=access");
    expect(await screen.findByRole("tab", { name: "Audit log" })).toBeTruthy();
    expect(screen.getByRole("tab", { name: "Overview" }).getAttribute("aria-selected")).toBe("true");
    cleanup();
    openProject({ ...meFor("DONE", { owner: false }), role: "CUSTOM", permissions: ["audit.view"] }, { myRole: "MEMBER", readOnly: true },
      ["audit.view"], {
        "GET /api/v1/projects/7/audit-events?limit=50": { status: 200, body: [{ auditEventId: 1, auditEventType: "COMMIT_CREATED",
          actorUserAccountId: 5, auditTargetDescription: "branch feature/x", occurredAt: new Date().toISOString() }] },
      }, "/projects/7?section=audit");
    expect(await screen.findByText("commit created")).toBeTruthy();
  });

  it("a project the server doesn't show is an error, not an empty page", async () => {
    fakeApi({
      "/api/v1/me": { status: 200, body: meFor("DONE", { owner: false }) },
      "/api/v1/auth/csrf": { status: 204 },
      "GET /api/v1/projects/9/overview": { status: 404, body: { status: 404, message: "Project not found" } },
    });
    openPage("/projects/9");
    expect(await screen.findByText("Project not found")).toBeTruthy();
  });
});

describe("project sections with edit rights", () => {
  const owner = { ...meFor("DONE"), permissions: [...OWNER_PERMISSIONS] };

  it("posts an announcement with a category and deletes one after confirming", async () => {
    const calls = openProject(owner, {}, ALL_PROJECT, {
      "GET /api/v1/projects/7/announcements": { status: 200, body: [{ announcementId: 4, sharedProjectId: 7, category: "BREAKING",
        title: "API v1 removed", body: "Use v2.", createdAt: new Date().toISOString() }] },
      "POST /api/v1/projects/7/announcements": { status: 201, body: {} },
      "DELETE /api/v1/projects/7/announcements/4": { status: 204 },
    }, "/projects/7?section=announcements");
    expect(await screen.findByText("API v1 removed")).toBeTruthy();
    expect(within(screen.getByText("API v1 removed").closest("li")!).getByText("Breaking")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Title"), { target: { value: "v2 is out" } });
    fireEvent.change(screen.getByLabelText("Category"), { target: { value: "RELEASE" } });
    fireEvent.change(screen.getByLabelText("Message"), { target: { value: "Read the notes." } });
    fireEvent.click(screen.getByRole("button", { name: "Post announcement" }));
    expect(await screen.findByText("Announcement posted.")).toBeTruthy();
    expect(bodyOf("POST", "/api/v1/projects/7/announcements")).toEqual({ title: "v2 is out", body: "Read the notes.", category: "RELEASE" });
    fireEvent.click(screen.getByRole("button", { name: "Delete" }));
    fireEvent.click(within(await screen.findByRole("dialog", { name: "Delete this announcement?" })).getByRole("button", { name: "Delete" }));
    await waitFor(() => expect(calls).toContain("DELETE /api/v1/projects/7/announcements/4"));
  });

  it("switches app preview and saves build files", async () => {
    const calls = openProject(owner, {}, ALL_PROJECT, {
      "GET /api/v1/projects/7/preview-settings": { status: 200, body: { previewEnabled: false } },
      "PUT /api/v1/projects/7/preview-settings": { status: 200, body: { previewEnabled: true } },
      "GET /api/v1/projects/7/build-files": { status: 200, body: { sharedProjectId: 7, fileNames: ["package.json"], updatedAt: null } },
      "PUT /api/v1/projects/7/build-files": { status: 200, body: { sharedProjectId: 7, fileNames: ["package.json", "pom.xml"], updatedAt: null } },
    }, "/projects/7?section=preview");
    expect(await screen.findByText("App preview is off.")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Turn on" }));
    await waitFor(() => expect(bodyOf("PUT", "/api/v1/projects/7/preview-settings")).toEqual({ previewEnabled: true }));
    fireEvent.click(screen.getByRole("tab", { name: "Build files" }));
    fireEvent.change(await screen.findByLabelText("Build files (one per line)"), { target: { value: "package.json\n pom.xml \n\n" } });
    fireEvent.click(screen.getByRole("button", { name: "Save build files" }));
    expect(await screen.findByText("Build files saved.")).toBeTruthy();
    expect(bodyOf("PUT", "/api/v1/projects/7/build-files")).toEqual({ fileNames: ["package.json", "pom.xml"] });
    expect(calls).toContain("PUT /api/v1/projects/7/build-files");
  });

  it("confirms a services proposal and shows only variable names, never values", async () => {
    const proposal = { version: 2, services: [{ image: "mongo:7", alias: "db", port: 27017, env: { MONGO_PASSWORD: "dev-only-value" } }],
      env: { API_KEY: "local-dev-value" }, setup: ["npm ci"], run: { web: { command: "npm run dev", port: 5173 } }, problems: [] };
    openProject(owner, {}, ALL_PROJECT, {
      "GET /api/v1/projects/7/services": { status: 200, body: { approvedImages: ["mongo:7"], proposed: proposal } },
      "PUT /api/v1/projects/7/services": { status: 200, body: { approvedImages: [] } },
    }, "/projects/7?section=services");
    expect(await screen.findByText("Proposed, waiting for confirmation")).toBeTruthy();
    expect(screen.getByText("API_KEY, MONGO_PASSWORD")).toBeTruthy();
    expect(screen.queryByText(/local-dev-value|dev-only-value/)).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Confirm the proposal" }));
    expect(await screen.findByText(/Services confirmed/)).toBeTruthy();
    expect(bodyOf("PUT", "/api/v1/projects/7/services")).toEqual({
      services: [{ image: "mongo:7", alias: "db", port: 27017, env: { MONGO_PASSWORD: "dev-only-value" } }],
      env: { API_KEY: "local-dev-value" }, setup: ["npm ci"], run: { web: { command: "npm run dev", port: 5173 } } });
  });
});
