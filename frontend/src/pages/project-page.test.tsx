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

const ANTI_LEAK = { copyLineLimit: 10, watermarkEnabled: true, bulkReadDetectionEnabled: true, bulkReadThreshold: 200, canEdit: true,
  alwaysOn: ["NO_DOWNLOADS", "FILES_STAY_ON_SERVER", "GIT_ISOLATION", "SERVER_READ_LIMITS", "AUDIT_LOGGING"],
  comingLater: ["BLUR_ON_FOCUS_LOSS", "SCREENSHOT_DETECTION"], updatedAt: null };

const tabNames = () => screen.getAllByRole("tab").map((tab) => tab.textContent);

describe("/projects/:id per role", () => {
  it("an owner gets every section", async () => {
    openProject(meFor("DONE"), { memberCount: 3, canManageAccess: true, workspaceStatus: "RUNNING", commitsBehind: 2 }, ALL_PROJECT);
    expect(await screen.findByRole("heading", { level: 1, name: "acme/payflow" })).toBeTruthy();
    expect(tabNames()).toEqual(["Overview", "Members & folders", "Build files", "Toolchains", "Services", "Tests", "Anti-leak",
      "Channel", "Audit log"]);
    expect(screen.getByText("2 commits behind")).toBeTruthy();
    expect(screen.getByText("3 members")).toBeTruthy();
    expect(screen.getByRole("link", { name: "Open workspace" }).getAttribute("href")).toBe("/workspace/7");
  });

  it("a developer with a folder sees the member sections read-only, not access or the audit log", async () => {
    openProject(meFor("DONE", { owner: false }), { myRole: "MEMBER", folder: "src" }, ["project.code.write"], {
      "GET /api/v1/projects/7/build-files": { status: 200, body: { sharedProjectId: 7, fileNames: ["package.json"], updatedAt: null } },
      "GET /api/v1/projects/7/channel?size=10": { status: 200, body: { items: [], nextCursor: null } },
      "GET /api/v1/messages/mutes": { status: 200, body: { projectIds: [], senderIds: [] } },
    });
    expect(await screen.findByText("Member · Folder src")).toBeTruthy();
    expect(tabNames()).toEqual(["Overview", "Build files", "Toolchains", "Services", "Tests", "Anti-leak", "Channel"]);
    fireEvent.click(screen.getByRole("tab", { name: "Build files" }));
    expect(await screen.findByText("package.json")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Save build files" })).toBeNull();
    fireEvent.click(screen.getByRole("tab", { name: "Channel" }));
    expect(await screen.findByText("No messages in this channel yet.")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Post to the channel" })).toBeTruthy(); // any member may post INFO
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

  it("the channel lists the project's messages, posts to it and mutes it", async () => {
    const calls = openProject(owner, {}, ALL_PROJECT, {
      "GET /api/v1/projects/7/channel?size=10": { status: 200, body: { items: [{ messageId: 4, level: "IMPORTANT",
        audience: "PROJECT", projectId: 7, subject: "API v1 removed", body: "Use v2.", sender: { userId: 2, name: "Dana Owner" },
        createdAt: new Date().toISOString(), copyLineLimit: 10, watermark: true }], nextCursor: null } },
      "GET /api/v1/messages/mutes": { status: 200, body: { projectIds: [], senderIds: [] } },
      "PUT /api/v1/messages/mutes/project/7": { status: 200, body: { projectIds: [7], senderIds: [] } },
      "GET /api/v1/messages/compose-options": { status: 200, body: { companyLevels: ["INFO", "IMPORTANT", "CRITICAL"],
        projectLevels: ["INFO", "IMPORTANT"], projects: [{ projectId: 7, name: "payflow", levels: ["INFO", "IMPORTANT"] }], recipients: [] } },
      "POST /api/v1/messages": { status: 201, body: {} },
    }, "/projects/7?section=channel");
    expect(await screen.findByText("API v1 removed")).toBeTruthy();
    expect(within(screen.getByText("API v1 removed").closest("li")!).getByText("Important")).toBeTruthy();
    expect(screen.getByTestId("watermark")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Mute this channel" }));
    await waitFor(() => expect(calls).toContain("PUT /api/v1/messages/mutes/project/7"));
    fireEvent.click(screen.getByRole("button", { name: "Post to the channel" }));
    const dialog = await screen.findByRole("dialog", { name: "New message" });
    fireEvent.change(await within(dialog).findByLabelText("Subject"), { target: { value: "v2 is out" } });
    fireEvent.change(within(dialog).getByLabelText("Level"), { target: { value: "IMPORTANT" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Send" }));
    await waitFor(() => expect(calls).toContain("POST /api/v1/messages"));
    expect(bodyOf("POST", "/api/v1/messages")).toEqual({ level: "IMPORTANT", audience: "PROJECT", projectId: 7, subject: "v2 is out" });
  });

  it("switches app preview and saves build files", async () => {
    const calls = openProject(owner, {}, ALL_PROJECT, {
      "GET /api/v1/projects/7/preview-settings": { status: 200, body: { previewEnabled: false } },
      "PUT /api/v1/projects/7/preview-settings": { status: 200, body: { previewEnabled: true } },
      "GET /api/v1/projects/7/build-files": { status: 200, body: { sharedProjectId: 7, fileNames: ["package.json"], updatedAt: null } },
      "PUT /api/v1/projects/7/build-files": { status: 200, body: { sharedProjectId: 7, fileNames: ["package.json", "pom.xml"], updatedAt: null } },
      "GET /api/v1/projects/7/anti-leak-settings": { status: 200, body: ANTI_LEAK },
    }, "/projects/7?section=anti-leak");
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

describe("the Anti-leak tab", () => {
  const owner = { ...meFor("DONE"), permissions: [...OWNER_PERMISSIONS] };

  it("an owner changes the copy limit, watermark and bulk-read detection; the server's locked and coming-later items are shown", async () => {
    const calls = openProject(owner, {}, ALL_PROJECT, {
      "GET /api/v1/projects/7/anti-leak-settings": { status: 200, body: ANTI_LEAK },
      "PUT /api/v1/projects/7/anti-leak-settings": { status: 200, body: { ...ANTI_LEAK, copyLineLimit: 0 } },
      "GET /api/v1/projects/7/preview-settings": { status: 200, body: { previewEnabled: false } },
    }, "/projects/7?section=anti-leak");
    const limit = await screen.findByLabelText("Copy limit (lines per copy)") as HTMLInputElement;
    expect(limit.value).toBe("10");
    fireEvent.change(limit, { target: { value: "0" } });
    fireEvent.click(screen.getByLabelText(/Show a watermark/));
    fireEvent.change(screen.getByLabelText(/Files within 10 minutes/), { target: { value: "50" } });
    fireEvent.click(screen.getByRole("button", { name: "Save settings" }));
    expect(await screen.findByText("Settings saved.")).toBeTruthy();
    expect(bodyOf("PUT", "/api/v1/projects/7/anti-leak-settings")).toEqual({ copyLineLimit: 0, watermarkEnabled: false,
      bulkReadDetectionEnabled: true, bulkReadThreshold: 50 });
    const locked = screen.getByRole("list", { name: "Always on" });
    expect(within(locked).getAllByRole("listitem")).toHaveLength(5);
    expect(within(locked).getByText(/Git isolation/)).toBeTruthy();
    expect(within(locked).getAllByText("always on")).toHaveLength(5);
    const coming = screen.getByRole("list", { name: "Coming later" });
    expect((within(coming).getByLabelText("Screenshot detection") as HTMLInputElement).disabled).toBe(true);
    expect(calls).toContain("GET /api/v1/projects/7/preview-settings");
  });

  it("turning bulk-read detection off disables its threshold; a threshold out of range can't be saved", async () => {
    openProject(owner, {}, ALL_PROJECT, {
      "GET /api/v1/projects/7/anti-leak-settings": { status: 200, body: ANTI_LEAK },
      "GET /api/v1/projects/7/preview-settings": { status: 200, body: { previewEnabled: false } },
    }, "/projects/7?section=anti-leak");
    const threshold = await screen.findByLabelText(/Files within 10 minutes/) as HTMLInputElement;
    fireEvent.change(threshold, { target: { value: "5" } });
    expect((screen.getByRole("button", { name: "Save settings" }) as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(screen.getByLabelText(/Detect bulk reading/));
    expect(threshold.disabled).toBe(true);
  });

  it("a member without project.settings.manage sees every setting read-only, with no Save", async () => {
    openProject(meFor("DONE", { owner: false }), { myRole: "MEMBER", folder: "src" }, ["project.code.write"], {
      "GET /api/v1/projects/7/anti-leak-settings": { status: 200, body: { ...ANTI_LEAK, canEdit: false } },
      "GET /api/v1/projects/7/preview-settings": { status: 200, body: { previewEnabled: true } },
    }, "/projects/7?section=anti-leak");
    expect(await screen.findByText("Your role can see these settings but not change them.")).toBeTruthy();
    expect((screen.getByLabelText("Copy limit (lines per copy)") as HTMLInputElement).disabled).toBe(true);
    expect((screen.getByLabelText(/Show a watermark/) as HTMLInputElement).disabled).toBe(true);
    expect((screen.getByLabelText(/Detect bulk reading/) as HTMLInputElement).disabled).toBe(true);
    expect(screen.queryByRole("button", { name: "Save settings" })).toBeNull();
    expect(await screen.findByText("App preview is on.")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Turn off" })).toBeNull();
  });
});

describe("the Tests section (Feature T)", () => {
  const owner = { ...meFor("DONE"), permissions: [...OWNER_PERMISSIONS] };
  const TESTS = {
    confirmed: null,
    proposed: { commands: ["npm test"], folder: null, timeoutMinutes: 10, version: null, source: "DETECTED", confirmedAt: null,
      updatedAt: null, problems: null },
    gateMode: "OFF", gateModeSetting: null, canManage: true, canBypass: true,
  };

  it("an owner confirms the proposal (or their own commands) and sets the gate", async () => {
    openProject(owner, {}, ALL_PROJECT, {
      "GET /api/v1/projects/7/tests": { status: 200, body: TESTS },
      "PUT /api/v1/projects/7/tests": { status: 200, body: { ...TESTS, gateMode: "REQUIRED",
        confirmed: { ...TESTS.proposed, version: 1, source: "MANUAL", commands: ["npm ci", "npm test"], folder: "web", timeoutMinutes: 15 } } },
      "PUT /api/v1/projects/7/tests/gate-mode": { status: 200, body: { ...TESTS, gateModeSetting: "WARN", gateMode: "WARN" } },
    }, "/projects/7?section=tests");
    expect(await screen.findByText("No test commands are confirmed yet: pushes are not checked.")).toBeTruthy();
    expect(screen.getByText("suggested by the build files")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Use the proposal" }));
    const commands = screen.getByLabelText("Commands (one per line, run in order)") as HTMLTextAreaElement;
    expect(commands.value).toBe("npm test");
    fireEvent.change(commands, { target: { value: "npm ci\nnpm test\n" } });
    fireEvent.change(screen.getByLabelText("Folder (optional, inside the workspace)"), { target: { value: " web " } });
    fireEvent.change(screen.getByLabelText("Time limit in minutes (1-60)"), { target: { value: "15" } });
    fireEvent.click(screen.getByRole("button", { name: "Confirm test commands" }));
    expect(await screen.findByText("Test commands confirmed.")).toBeTruthy();
    expect(bodyOf("PUT", "/api/v1/projects/7/tests")).toEqual({ commands: ["npm ci", "npm test"], folder: "web", timeoutMinutes: 15 });

    fireEvent.change(screen.getByLabelText("Before a push or pull request"), { target: { value: "WARN" } });
    fireEvent.click(screen.getByRole("button", { name: "Save gate" }));
    expect(await screen.findByText("Test gate saved.")).toBeTruthy();
    expect(bodyOf("PUT", "/api/v1/projects/7/tests/gate-mode")).toEqual({ mode: "WARN" });
  });

  it("a member sees the confirmed commands and the gate, read-only; a refused proposal shows its problems", async () => {
    openProject(meFor("DONE", { owner: false }), { myRole: "MEMBER", folder: "src" }, ["project.code.write"], {
      "GET /api/v1/projects/7/tests": { status: 200, body: { ...TESTS, canManage: false, canBypass: false, gateMode: "REQUIRED",
        confirmed: { ...TESTS.proposed, version: 2, source: "MANUAL", commands: ["cargo test"] },
        proposed: { ...TESTS.proposed, source: "REPOSITORY", commands: [], problems: ["test.image: unknown key"] } } },
    }, "/projects/7?section=tests");
    expect(await screen.findByText("Your role can see the tests but not change them.")).toBeTruthy();
    expect(screen.getByText("cargo test")).toBeTruthy();
    expect(screen.getByText("v2")).toBeTruthy();
    expect(screen.getByText("test.image: unknown key")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Confirm test commands" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Save gate" })).toBeNull();
    expect((screen.getByLabelText("Before a push or pull request") as HTMLSelectElement).disabled).toBe(true);
    expect(screen.getByText("Now: Required: tests must pass on the commit")).toBeTruthy();
  });
});

