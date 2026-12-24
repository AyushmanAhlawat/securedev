import { afterEach, describe, expect, it, vi } from "vitest";
import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { appConfig } from "@/config";
import { bodyOf, fakeApi, homeProject, meFor } from "@/test/fake-api";
import { openPage } from "@/test/open-page";

// Monaco does not run in jsdom: a plain text box stands in for the editor (same props).
vi.mock("@/components/workspace/code-editor", () => ({
  default: (props: { path: string; value: string; readOnly: boolean; onChange: (path: string, value: string) => void; onCopyBlocked: () => void }) => (
    <div>
      <textarea aria-label={`Editor ${props.path}`} value={props.value} readOnly={props.readOnly}
                onChange={(event) => props.onChange(props.path, event.target.value)} />
      <button type="button" onClick={props.onCopyBlocked}>Copy too much</button>
    </div>
  ),
}));
// xterm needs a real browser: a stand-in shows which workspace each terminal tab is for.
vi.mock("@/components/workspace/terminal-view", () => ({
  default: (props: { workspaceId: string; visible: boolean }) => <div data-testid="terminal-stub">shell in {props.workspaceId}{props.visible ? " (shown)" : ""}</div>,
}));
vi.mock("@/components/workspace/code-diff", () => ({
  default: (props: { original: string; modified: string }) => <div data-testid="diff">{props.original} | {props.modified}</div>,
}));

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

const WS = "/api/v1/workspaces/ws-1";
const ROOT = [{ name: "src", type: "DIRECTORY", path: "src" }, { name: "README.md", type: "FILE", path: "README.md" }];
const SRC = [{ name: "App.java", type: "FILE", path: "src/App.java" }];
const APP = { path: "src/App.java", content: "class App {}\n", sizeBytes: 13, lastModified: "2026-12-23T10:00:00Z", version: "v1" };
const content = (path: string) => `${WS}/files/content?path=${encodeURIComponent(path)}`;

/** Feature T: GET …/test-runs (the gate for the current commit and the latest runs). */
function testRuns({ testsDefined = true, mode = "REQUIRED", verdict = "NONE", canBypass = false, runs = [] as unknown[] } = {}) {
  const blocked = mode === "REQUIRED" && verdict !== "PASSED";
  return { workspaceId: "ws-1", testsDefined, runs, gate: { mode, branchName: "fix/login", headSha: "abc1234def", cleanWorkTree: true,
    verdict, blocked, warned: mode === "WARN" && verdict !== "PASSED",
    message: blocked ? (verdict === "FAILED" ? "Tests failed for this commit" : "Run the tests for this commit first") : null, canBypass } };
}

function testRun(status: string, extra: Record<string, unknown> = {}) {
  return { runId: 5, commitSha: "abc1234def", cleanWorkTree: true, status, commandCount: 2, failedCommandNumber: null, exitCode: null,
    failureReason: null, missingTool: null, startedAt: new Date().toISOString(), finishedAt: null, durationSeconds: 3, log: null,
    logTruncated: false, ...extra };
}

/** The default member has linked their GitHub account (branches, commits and pull requests need it). */
const linked = (me: ReturnType<typeof meFor>): ReturnType<typeof meFor> => ({ ...me, user: { ...me.user, githubLogin: "dana" } });

function openWorkspace({ me = linked(meFor("DONE")), permissions = ["project.code.write"], project = {}, extra = {} as Record<string, unknown>,
                         workspaceStatus = "READY" } = {}) {
  const calls = fakeApi({
    "/api/v1/me": { status: 200, body: me },
    "/api/v1/auth/csrf": { status: 204 },
    "GET /api/v1/projects/7/overview": { status: 200, body: { project: homeProject({ workspaceStatus: "RUNNING", ...project }), permissions } },
    "POST /api/v1/workspaces": { status: workspaceStatus === "READY" ? 200 : 202,
      body: { workspaceId: "ws-1", sharedProjectId: 7, githubRepoFullName: "acme/payflow", status: workspaceStatus } },
    [`GET ${WS}/sync-status`]: { status: 200, body: { currentBranchName: "feature/login", defaultBranchName: "main", commitsBehind: 2, uncommittedChangeCount: 0 } },
    [`GET ${WS}/anti-leak-policy`]: { status: 200, body: { copyLineLimit: 5, watermarkEnabled: true, watermarkText: "x" } },
    [`GET ${WS}/files`]: { status: 200, body: ROOT },
    [`GET ${WS}/files?path=src`]: { status: 200, body: SRC },
    [`GET ${content("src/App.java")}`]: { status: 200, body: APP },
    [`GET ${WS}/services-status`]: { status: 200, body: { workspaceId: "ws-1", services: [] } },
    [`GET ${WS}/view-state`]: { status: 200, body: { tabs: [], activePath: null, panel: null } },
    [`PUT ${WS}/view-state`]: { status: 200, body: {} },
    "GET /api/v1/me/editor-settings": { status: 200, body: { autosave: false } },
    [`GET ${WS}/setup-log`]: { status: 200, body: { workspaceId: "ws-1", state: "NONE" } },
    [`GET ${WS}/test-runs`]: { status: 200, body: testRuns({ testsDefined: false, mode: "OFF" }) },
    ...(extra as Record<string, { status: number; body?: unknown }>),
  });
  openPage("/workspace/7");
  return calls;
}

async function openApp() {
  fireEvent.click(await screen.findByRole("button", { name: "src" }));
  fireEvent.click(await screen.findByRole("button", { name: "App.java" }));
  return await screen.findByLabelText("Editor src/App.java") as HTMLTextAreaElement;
}

const ctrl = (key: string) => fireEvent.keyDown(window, { key, ctrlKey: true });

describe("/workspace/:projectId opening", () => {
  it("shows the branch, the member's badges and the root folder; folders list only when opened", async () => {
    const calls = openWorkspace({ project: { folder: "src", myRole: "MEMBER" } });
    expect(await screen.findByRole("heading", { level: 1, name: "acme/payflow" })).toBeTruthy();
    expect(await screen.findByText("feature/login")).toBeTruthy();
    expect(screen.getByText("folder src")).toBeTruthy();
    expect(screen.getByText("2 commits behind")).toBeTruthy();
    expect(await screen.findByRole("button", { name: "README.md" })).toBeTruthy();
    expect(calls).not.toContain(`GET ${WS}/files?path=src`);
    fireEvent.click(screen.getByRole("button", { name: "src" }));
    expect(await screen.findByRole("button", { name: "App.java" })).toBeTruthy();
  });

  it("waits while the workspace is prepared, then opens it", async () => {
    const previous = appConfig.workspace.preparePollIntervalMs;
    (appConfig.workspace as { preparePollIntervalMs: number }).preparePollIntervalMs = 5;
    let asked = 0;
    openWorkspace({ workspaceStatus: "CREATING", extra: {
      [`GET ${WS}`]: () => ({ status: 200, body: { workspaceId: "ws-1", sharedProjectId: 7, githubRepoFullName: "acme/payflow",
        status: ++asked < 2 ? "CREATING" : "READY" } }),
    } });
    expect(await screen.findByText("Preparing your workspace…")).toBeTruthy();
    expect(await screen.findByRole("button", { name: "README.md" })).toBeTruthy();
    (appConfig.workspace as { preparePollIntervalMs: number }).preparePollIntervalMs = previous;
  });

  it("someone who is not a member gets an explanation, and no workspace is opened", async () => {
    const calls = openWorkspace({ project: { member: false, myRole: null } });
    expect(await screen.findByText(/not a member of this project/)).toBeTruthy();
    expect(screen.getByRole("link", { name: "Open the project page" }).getAttribute("href")).toBe("/projects/7");
    expect(calls).not.toContain("POST /api/v1/workspaces");
  });
});

describe("editing", () => {
  it("opens a file in a tab, marks it unsaved, saves with Ctrl+S and the version it opened; content never reaches storage", async () => {
    const stored = vi.spyOn(Storage.prototype, "setItem");
    const calls = openWorkspace({ extra: { [`PUT ${content("src/App.java")}`]: { status: 200, body: { ...APP, content: "x", version: "v2" } } } });
    const editor = await openApp();
    expect(editor.value).toBe("class App {}\n");
    fireEvent.change(editor, { target: { value: "class App { int x; }\n" } });
    expect(screen.getByLabelText("unsaved")).toBeTruthy();
    ctrl("s");
    await waitFor(() => expect(calls).toContain(`PUT ${content("src/App.java")}`));
    expect(bodyOf("PUT", content("src/App.java"))).toEqual({ content: "class App { int x; }\n", expectedVersion: "v1" });
    await waitFor(() => expect(screen.queryByLabelText("unsaved")).toBeNull());
    expect(stored.mock.calls.some(([, value]) => String(value).includes("class App"))).toBe(false);
    const watermarks = screen.getAllByTestId("watermark");
    expect(watermarks).toHaveLength(2); // over the editor and over the terminal
    for (const watermark of watermarks) expect(watermark.textContent).toContain("Dana Owner · Demo Company · ");
  });

  it("a file changed elsewhere shows both versions; keeping mine saves over the version now there", async () => {
    let puts = 0;
    const calls = openWorkspace({ extra: {
      [`PUT ${content("src/App.java")}`]: () => (++puts === 1
        ? { status: 409, body: { status: 409, message: "File changed since you opened it" } }
        : { status: 200, body: { ...APP, version: "v3" } }),
      [`GET ${content("src/App.java")}`]: () => ({ status: 200, body: puts === 0 ? APP : { ...APP, content: "class App { theirs }\n", version: "v2" } }),
    } });
    const editor = await openApp();
    fireEvent.change(editor, { target: { value: "class App { mine }\n" } });
    ctrl("s");
    const dialog = await screen.findByRole("dialog", { name: "App.java changed elsewhere" });
    expect((await within(dialog).findByTestId("diff")).textContent).toBe("class App { theirs }\n | class App { mine }\n");
    fireEvent.click(within(dialog).getByRole("button", { name: "Keep my version" }));
    await waitFor(() => expect(calls.filter((call) => call === `PUT ${content("src/App.java")}`)).toHaveLength(2));
    expect(bodyOf("PUT", content("src/App.java"))).toEqual({ content: "class App { mine }\n", expectedVersion: "v2" });
  });

  it("or takes the file as it is now", async () => {
    let read = 0;
    openWorkspace({ extra: {
      [`PUT ${content("src/App.java")}`]: { status: 409, body: { status: 409, message: "File changed since you opened it" } },
      [`GET ${content("src/App.java")}`]: () => ({ status: 200, body: ++read === 1 ? APP : { ...APP, content: "theirs\n", version: "v2" } }),
    } });
    const editor = await openApp();
    fireEvent.change(editor, { target: { value: "mine\n" } });
    ctrl("s");
    fireEvent.click(await screen.findByRole("button", { name: "Use the file as it is now" }));
    await waitFor(() => expect((screen.getByLabelText("Editor src/App.java") as HTMLTextAreaElement).value).toBe("theirs\n"));
    expect(screen.queryByLabelText("unsaved")).toBeNull();
  });

  it("a file over 5 MB says so instead of opening", async () => {
    openWorkspace({ extra: { [`GET ${content("README.md")}`]: { status: 413, body: { status: 413, message: "too large" } } } });
    fireEvent.click(await screen.findByRole("button", { name: "README.md" }));
    expect(await screen.findByText(/larger than 5 MB/)).toBeTruthy();
  });

  it("closing a tab with unsaved changes asks first", async () => {
    openWorkspace();
    const editor = await openApp();
    fireEvent.change(editor, { target: { value: "changed" } });
    fireEvent.click(screen.getByRole("button", { name: "Close App.java" }));
    const confirm = await screen.findByRole("dialog", { name: "Close App.java without saving?" });
    fireEvent.click(within(confirm).getByRole("button", { name: "Close without saving" }));
    await waitFor(() => expect(screen.queryByLabelText("Editor src/App.java")).toBeNull());
  });

  it("Ctrl+P opens a file by part of its name", async () => {
    openWorkspace();
    await screen.findByRole("button", { name: "README.md" });
    ctrl("p");
    const dialog = await screen.findByRole("dialog", { name: "Open a file" });
    fireEvent.change(within(dialog).getByLabelText("File name"), { target: { value: "read" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "README.md" }));
    await waitFor(() => expect(screen.queryByRole("dialog", { name: "Open a file" })).toBeNull());
  });

  it("a copy over the project's limit is reported to the server and explained", async () => {
    const calls = openWorkspace({ extra: { [`POST ${WS}/security-events`]: { status: 202 } } });
    await openApp();
    fireEvent.click(screen.getByRole("button", { name: "Copy too much" }));
    expect(await screen.findByText("You can copy at most 5 lines at a time in this project.")).toBeTruthy();
    await waitFor(() => expect(calls).toContain(`POST ${WS}/security-events`));
    expect(bodyOf("POST", `${WS}/security-events`)).toEqual({ type: "COPY_BLOCKED", count: 1 });
  });
});

describe("read-only", () => {
  it("a viewer gets no write controls, a read-only editor, and Ctrl+S saves nothing", async () => {
    const calls = openWorkspace({ me: { ...meFor("DONE", { owner: false }), role: "VIEWER", permissions: [] }, permissions: [],
      project: { readOnly: true, myRole: "MEMBER" } });
    const editor = await openApp();
    expect(editor.readOnly).toBe(true);
    expect(screen.getByText("read-only")).toBeTruthy();
    for (const name of ["New file", "New folder", "Rename", "Delete"]) expect(screen.queryByRole("button", { name })).toBeNull();
    ctrl("s");
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(calls.some((call) => call.startsWith("PUT "))).toBe(false);
  });
});

describe("files and folders", () => {
  it("creates a file in the selected folder (and opens it) and a folder", async () => {
    const calls = openWorkspace({ extra: {
      [`POST ${content("src/util.js")}`]: { status: 201, body: { ...APP, path: "src/util.js", content: "" } },
      [`GET ${content("src/util.js")}`]: { status: 200, body: { ...APP, path: "src/util.js", content: "" } },
      [`POST ${WS}/files/folders?path=src%2Flib`]: { status: 201, body: { name: "lib", type: "DIRECTORY", path: "src/lib" } },
    } });
    fireEvent.click(await screen.findByRole("button", { name: "src" }));
    fireEvent.click(screen.getByRole("button", { name: "New file" }));
    const dialog = await screen.findByRole("dialog", { name: "New file in src" });
    fireEvent.change(within(dialog).getByLabelText("Name"), { target: { value: "../x" } });
    expect(within(dialog).getByText(/Use a name without/)).toBeTruthy();
    expect((within(dialog).getByRole("button", { name: "Create" }) as HTMLButtonElement).disabled).toBe(true);
    fireEvent.change(within(dialog).getByLabelText("Name"), { target: { value: "util.js" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Create" }));
    expect(await screen.findByLabelText("Editor src/util.js")).toBeTruthy();
    expect(calls.filter((call) => call === `GET ${WS}/files?path=src`).length).toBeGreaterThan(1);

    fireEvent.click(screen.getByRole("button", { name: "New folder" }));
    const folderDialog = await screen.findByRole("dialog", { name: "New folder in src" });
    fireEvent.change(within(folderDialog).getByLabelText("Name"), { target: { value: "lib" } });
    fireEvent.click(within(folderDialog).getByRole("button", { name: "Create" }));
    await waitFor(() => expect(calls).toContain(`POST ${WS}/files/folders?path=src%2Flib`));
  });

  it("renames the selected file and its open tab follows; deletes a folder only after a recursive confirm", async () => {
    const calls = openWorkspace({ extra: {
      [`POST ${WS}/files/rename?from=src%2FApp.java&to=src%2FMain.java`]: { status: 200, body: { name: "Main.java", type: "FILE", path: "src/Main.java" } },
      [`DELETE ${WS}/files?path=src&recursive=true`]: { status: 200, body: { path: "src", type: "DIRECTORY", removedEntries: 3 } },
    } });
    await openApp();
    fireEvent.click(screen.getByRole("button", { name: "Rename" }));
    const dialog = await screen.findByRole("dialog", { name: "Rename App.java" });
    fireEvent.change(within(dialog).getByLabelText("Name"), { target: { value: "Main.java" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Rename" }));
    expect(await screen.findByLabelText("Editor src/Main.java")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "src" }));
    fireEvent.click(screen.getByRole("button", { name: "Delete" }));
    const confirm = await screen.findByRole("dialog", { name: "Delete the folder src and everything in it?" });
    fireEvent.click(within(confirm).getByRole("button", { name: "Delete" }));
    await waitFor(() => expect(calls).toContain(`DELETE ${WS}/files?path=src&recursive=true`));
    await waitFor(() => expect(screen.queryByLabelText("Editor src/Main.java")).toBeNull());
  });

  it("a server refusal is shown in the dialog (e.g. renaming onto an existing file)", async () => {
    openWorkspace({ extra: {
      [`POST ${WS}/files/rename?from=README.md&to=src`]: { status: 409, body: { status: 409, message: "A file or folder with this name already exists" } },
    } });
    fireEvent.click(await screen.findByRole("button", { name: "README.md" }));
    fireEvent.click(screen.getByRole("button", { name: "Rename" }));
    const dialog = await screen.findByRole("dialog", { name: "Rename README.md" });
    fireEvent.change(within(dialog).getByLabelText("Name"), { target: { value: "src" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Rename" }));
    expect(await within(dialog).findByText("A file or folder with this name already exists")).toBeTruthy();
  });
});

describe("the panel: terminals, services, setup", () => {
  it("a writer gets a terminal at once, up to three, each closable; the watermark covers them", async () => {
    openWorkspace();
    const panel = await screen.findByRole("region", { name: "Workspace panel" });
    expect(within(panel).getByRole("tab", { name: "Terminal 1" }).getAttribute("aria-selected")).toBe("true");
    expect(await within(panel).findByText("shell in ws-1 (shown)")).toBeTruthy();
    expect(within(panel).getAllByTestId("watermark").length).toBe(1);
    fireEvent.click(within(panel).getByRole("button", { name: "New terminal" }));
    fireEvent.click(within(panel).getByRole("button", { name: "New terminal" }));
    expect(within(panel).getAllByRole("tab").map((tab) => tab.textContent)).toEqual(["Terminal 1", "Terminal 2", "Terminal 3", "Services", "Setup", "Tests", "Preview"]);
    expect((within(panel).getByRole("button", { name: "New terminal" }) as HTMLButtonElement).disabled).toBe(true);
    expect(await within(panel).findAllByTestId("terminal-stub")).toHaveLength(3);
    fireEvent.click(within(panel).getByRole("button", { name: "Close terminal 2" }));
    expect(within(panel).queryByRole("tab", { name: "Terminal 2" })).toBeNull();
    expect(within(panel).getAllByTestId("terminal-stub")).toHaveLength(2);
  });

  it("a viewer gets no terminal and cannot run setup", async () => {
    openWorkspace({ me: { ...meFor("DONE", { owner: false }), role: "VIEWER", permissions: [] }, permissions: [],
      project: { readOnly: true, myRole: "MEMBER" } });
    const panel = await screen.findByRole("region", { name: "Workspace panel" });
    expect(within(panel).getByRole("tab", { name: "Services" }).getAttribute("aria-selected")).toBe("true");
    expect(within(panel).queryByRole("tab", { name: /Terminal/ })).toBeNull();
    expect(within(panel).queryByRole("button", { name: "New terminal" })).toBeNull();
    fireEvent.click(within(panel).getByRole("tab", { name: "Setup" }));
    expect(await within(panel).findByText("No setup has run in this workspace.")).toBeTruthy();
    expect(within(panel).queryByRole("button", { name: "Run setup again" })).toBeNull();
  });

  it("services show running or failed with the reason, and refresh on request", async () => {
    let asked = 0;
    const calls = openWorkspace({ extra: { [`GET ${WS}/services-status`]: () => ({ status: 200, body: { workspaceId: "ws-1", services: [
      { alias: "db", image: "mongo:7", port: 27017, state: "RUNNING" },
      { alias: "cache", image: "redis:7", port: 6379, state: "FAILED", reason: asked++ === 0 ? "image not approved" : "still failing" }] } }) } });
    const panel = await screen.findByRole("region", { name: "Workspace panel" });
    fireEvent.click(within(panel).getByRole("tab", { name: "Services" }));
    expect(await within(panel).findByText("image not approved")).toBeTruthy();
    expect(within(panel).getByText("running")).toBeTruthy();
    expect(within(panel).getByText("failed")).toBeTruthy();
    fireEvent.click(within(panel).getByRole("button", { name: "Refresh" }));
    expect(await within(panel).findByText("still failing")).toBeTruthy();
    expect(calls.filter((call) => call === `GET ${WS}/services-status`)).toHaveLength(2);
  });

  it("the setup log shows how it ended; run again starts it and the log is followed while it runs", async () => {
    const previous = appConfig.workspace.setupPollIntervalMs;
    (appConfig.workspace as { setupPollIntervalMs: number }).setupPollIntervalMs = 5;
    let phase: "failed" | "running" | "done" = "failed";
    let polls = 0;
    const calls = openWorkspace({ extra: {
      [`GET ${WS}/setup-log`]: () => {
        if (phase === "running" && ++polls > 1) phase = "done";
        return { status: 200, body: phase === "failed"
          ? { state: "FAILED", attemptNumber: 1, definitionVersion: 2, durationSeconds: 9, failedCommandNumber: 2, commandCount: 3, log: "npm ERR! missing script" }
          : phase === "running" ? { state: "RUNNING", attemptNumber: 2, log: "▶ setup command 1 of 3" }
            : { state: "SUCCEEDED", attemptNumber: 2, log: "done" } };
      },
      [`POST ${WS}/setup-runs`]: () => { phase = "running"; return { status: 202, body: { state: "RUNNING" } }; },
    } });
    const panel = await screen.findByRole("region", { name: "Workspace panel" });
    fireEvent.click(within(panel).getByRole("tab", { name: "Setup" }));
    expect(await within(panel).findByText("command 2 of 3 failed")).toBeTruthy();
    expect(within(panel).getByText("npm ERR! missing script")).toBeTruthy();
    fireEvent.click(within(panel).getByRole("button", { name: "Run setup again" }));
    await waitFor(() => expect(calls).toContain(`POST ${WS}/setup-runs`));
    expect(await within(panel).findByText("succeeded")).toBeTruthy();
    expect(within(panel).getByText("Attempt 2")).toBeTruthy();
    (appConfig.workspace as { setupPollIntervalMs: number }).setupPollIntervalMs = previous;
  });

  it("asking too often shows the server's answer", async () => {
    openWorkspace({ extra: { [`POST ${WS}/setup-runs`]: { status: 429, body: { status: 429, message: "Setup was started a moment ago; try again in a minute" } } } });
    const panel = await screen.findByRole("region", { name: "Workspace panel" });
    fireEvent.click(within(panel).getByRole("tab", { name: "Setup" }));
    fireEvent.click(await within(panel).findByRole("button", { name: "Run setup again" }));
    expect(await within(panel).findByText("Setup was started a moment ago; try again in a minute")).toBeTruthy();
  });
});

describe("changes and git", () => {
  const CHANGES = [
    { path: "src/App.java", previousPath: null, changeType: "MODIFIED" },
    { path: "src/New.java", previousPath: null, changeType: "UNTRACKED" },
  ];
  const DIFF = "diff --git a/src/App.java b/src/App.java\n--- a/src/App.java\n+++ b/src/App.java\n@@ -1 +1 @@\n-class Old {}\n+class App {}\n";

  async function openChanges(extra: Record<string, unknown> = {}, options: Parameters<typeof openWorkspace>[0] = {}) {
    const calls = openWorkspace({ ...options, extra: { [`GET ${WS}/changes`]: { status: 200, body: CHANGES }, ...extra } });
    fireEvent.click(await screen.findByRole("tab", { name: "Changes" }));
    await screen.findByRole("button", { name: "Compare src/App.java" });
    return calls;
  }

  it("lists the changes with their kind; reads them again on focus and after a save, never on a timer", async () => {
    const calls = openWorkspace({ extra: {
      [`GET ${WS}/changes`]: { status: 200, body: CHANGES },
      [`PUT ${content("src/App.java")}`]: { status: 200, body: { ...APP, version: "v2" } },
    } });
    const editor = await openApp();
    fireEvent.click(screen.getByRole("tab", { name: "Changes" }));
    expect(await screen.findByRole("button", { name: "Compare src/New.java" })).toBeTruthy();
    expect(await screen.findByRole("tab", { name: "Changes (2)" })).toBeTruthy();
    expect(screen.getByText("M")).toBeTruthy();
    expect(screen.getByText("U")).toBeTruthy();
    const reads = () => calls.filter((call) => call === `GET ${WS}/changes`).length;
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(reads()).toBe(1);
    fireEvent.focus(window);
    await waitFor(() => expect(reads()).toBe(2));
    fireEvent.change(editor, { target: { value: "class App { x }\n" } });
    ctrl("s");
    await waitFor(() => expect(reads()).toBe(3));
  });

  it("compares a changed file side by side (the committed version rebuilt from the diff) and a new file against nothing", async () => {
    await openChanges({ [`GET ${WS}/diff?path=src%2FApp.java`]: { status: 200, body: { path: "src/App.java", diffText: DIFF, truncated: false } },
      [`GET ${content("src/New.java")}`]: { status: 200, body: { ...APP, path: "src/New.java", content: "class New {}\n" } } });
    fireEvent.click(screen.getByRole("button", { name: "Compare src/App.java" }));
    const dialog = await screen.findByRole("dialog", { name: "Changes in src/App.java" });
    expect((await within(dialog).findByTestId("diff")).textContent).toBe("class Old {}\n | class App {}\n");
    fireEvent.click(within(dialog).getByRole("button", { name: "Close" }));
    fireEvent.click(screen.getByRole("button", { name: "Compare src/New.java" }));
    const newDialog = await screen.findByRole("dialog", { name: "Changes in src/New.java" });
    expect((await within(newDialog).findByTestId("diff")).textContent).toBe(" | class New {}\n");
  });

  it("a change too large to compare is shown as text", async () => {
    await openChanges({ [`GET ${WS}/diff?path=src%2FApp.java`]: { status: 200, body: { path: "src/App.java", diffText: "@@ -1 +1 @@\n-a", truncated: true } } });
    fireEvent.click(screen.getByRole("button", { name: "Compare src/App.java" }));
    const dialog = await screen.findByRole("dialog", { name: "Changes in src/App.java" });
    expect(await within(dialog).findByText(/larger than the limit/)).toBeTruthy();
    expect(within(dialog).queryByTestId("diff")).toBeNull();
  });

  it("commits the selected files (or all), then reads the changes and the branch again", async () => {
    const calls = await openChanges({ [`POST ${WS}/commits`]: { status: 201, body: { commitSha: "abcdef1234", branchName: "feature/login" } } });
    fireEvent.click(screen.getByRole("checkbox", { name: "Select src/App.java" }));
    fireEvent.change(screen.getByLabelText("Commit message"), { target: { value: "Fix login" } });
    fireEvent.click(screen.getByRole("button", { name: "Commit 1 file" }));
    expect(await screen.findByText("Committed abcdef1 on feature/login.")).toBeTruthy();
    expect(bodyOf("POST", `${WS}/commits`)).toEqual({ message: "Fix login", paths: ["src/App.java"] });
    expect(calls.filter((call) => call === `GET ${WS}/sync-status`)).toHaveLength(2);
    expect(calls.filter((call) => call === `GET ${WS}/changes`).length).toBeGreaterThan(1);

    fireEvent.change(screen.getByLabelText("Commit message"), { target: { value: "Everything" } });
    fireEvent.click(screen.getByRole("button", { name: "Commit all" }));
    await waitFor(() => expect(bodyOf("POST", `${WS}/commits`)).toEqual({ message: "Everything", paths: null }));
  });

  it("discards the selected files after confirming; the explorer reads them again", async () => {
    const calls = await openChanges({ [`POST ${WS}/changes/discard`]: { status: 200, body: { discardedFileCount: 1, remainingChangeCount: 1 } } });
    fireEvent.click(screen.getByRole("checkbox", { name: "Select src/New.java" }));
    fireEvent.click(screen.getByRole("button", { name: "Discard" }));
    const confirm = await screen.findByRole("dialog", { name: "Discard the change to 1 file?" });
    fireEvent.click(within(confirm).getByRole("button", { name: "Discard" }));
    expect(await screen.findByText("1 file discarded.")).toBeTruthy();
    expect(bodyOf("POST", `${WS}/changes/discard`)).toEqual({ paths: ["src/New.java"] });
    expect(calls.filter((call) => call === `GET ${WS}/files`).length).toBeGreaterThan(1);
  });

  it("creates a branch, pushes it and opens a pull request with a link to it", async () => {
    await openChanges({
      [`POST ${WS}/branches`]: { status: 201, body: { branchName: "fix/login", baseBranchName: "main" } },
      [`POST ${WS}/push`]: { status: 200, body: { branchName: "fix/login", commitSha: "abc" } },
      [`POST ${WS}/pull-requests`]: { status: 201, body: { pullRequestNumber: 12, pullRequestUrl: "https://github.com/acme/payflow/pull/12",
        headBranchName: "fix/login", baseBranchName: "main" } },
    });
    fireEvent.click(screen.getByRole("button", { name: "New branch" }));
    const branchDialog = await screen.findByRole("dialog", { name: "New branch from here" });
    fireEvent.change(within(branchDialog).getByLabelText("Branch name"), { target: { value: "fix/login" } });
    fireEvent.click(within(branchDialog).getByRole("button", { name: "Create branch" }));
    expect(await screen.findByText("Now on fix/login.")).toBeTruthy();
    expect(bodyOf("POST", `${WS}/branches`)).toEqual({ name: "fix/login" });

    fireEvent.click(screen.getByRole("button", { name: "Push" }));
    expect(await screen.findByText("Pushed fix/login to GitHub.")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Open pull request" }));
    const prDialog = await screen.findByRole("dialog", { name: "Open a pull request" });
    fireEvent.change(within(prDialog).getByLabelText("Title"), { target: { value: "Fix login" } });
    fireEvent.change(within(prDialog).getByLabelText("Description"), { target: { value: "Closes #3" } });
    fireEvent.click(within(prDialog).getByRole("button", { name: "Open pull request" }));
    expect(await screen.findByText(/Pull request #12 opened/)).toBeTruthy();
    expect(screen.getByRole("link", { name: "View on GitHub" }).getAttribute("href")).toBe("https://github.com/acme/payflow/pull/12");
    expect(bodyOf("POST", `${WS}/pull-requests`)).toEqual({ title: "Fix login", body: "Closes #3" });
  });

  it("a viewer sees the changes but no git actions and no update banner", async () => {
    await openChanges({}, { me: { ...meFor("DONE", { owner: false }), role: "VIEWER", permissions: [] }, permissions: [],
      project: { readOnly: true, myRole: "MEMBER" } });
    for (const name of ["Discard", "Push", "New branch", "Open pull request", "Commit all", "Update now"]) {
      expect(screen.queryByRole("button", { name })).toBeNull();
    }
    expect(screen.queryByRole("checkbox", { name: "Select src/App.java" })).toBeNull();
  });
});

describe("main was updated", () => {
  it("without a linked GitHub account: a hint to link it; branch, commit, push, pull request and update are off", async () => {
    openWorkspace({ me: meFor("DONE"), extra: {
      [`GET ${WS}/changes`]: { status: 200, body: [{ path: "src/App.java", previousPath: null, changeType: "MODIFIED" }] },
      [`GET ${WS}/sync-status`]: { status: 200, body: { currentBranchName: "main", defaultBranchName: "main", commitsBehind: 1, uncommittedChangeCount: 1 } },
    } });
    expect(await screen.findByText("To update, link your GitHub account first:")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Update now" })).toBeNull();
    fireEvent.click(await screen.findByRole("tab", { name: "Changes" }));
    await screen.findByRole("button", { name: "Compare src/App.java" });
    expect(screen.getByText(/To create branches, commit, push or open pull requests/)).toBeTruthy();
    for (const name of ["New branch", "Push", "Open pull request"]) {
      expect((screen.getByRole("button", { name }) as HTMLButtonElement).disabled).toBe(true);
    }
    fireEvent.change(screen.getByLabelText("Commit message"), { target: { value: "x" } });
    expect((screen.getByRole("button", { name: "Commit all" }) as HTMLButtonElement).disabled).toBe(true);
    expect(screen.getAllByRole("link", { name: "Settings → Profile" })[0].getAttribute("href")).toBe("/settings/profile");
  });

  it("updates now, then reads the branch and the files again", async () => {
    let behind = 2;
    const calls = openWorkspace({ extra: {
      [`GET ${WS}/sync-status`]: () => ({ status: 200, body: { currentBranchName: "feature/login", defaultBranchName: "main", commitsBehind: behind, uncommittedChangeCount: 0 } }),
      [`POST ${WS}/update-from-default-branch`]: () => { behind = 0; return { status: 200, body: { outcome: "MERGED", newHeadSha: "abc" } }; },
    } });
    expect(await screen.findByText("main was updated (2 commits you don't have).")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Update now" }));
    await waitFor(() => expect(screen.queryByText(/main was updated/)).toBeNull());
    expect(calls.filter((call) => call === `GET ${WS}/files`).length).toBeGreaterThan(1);
  });

  it("asks to commit first, or lists the conflicting files (nothing changed)", async () => {
    let attempt = 0;
    openWorkspace({ extra: { [`POST ${WS}/update-from-default-branch`]: () => (++attempt === 1
      ? { status: 409, body: { status: 409, message: "Commit your changes first" } }
      : { status: 409, body: { status: 409, message: "The update conflicts with your changes", conflictingPaths: ["src/App.java"] } }) } });
    fireEvent.click(await screen.findByRole("button", { name: "Update now" }));
    expect(await screen.findByText("Commit your changes first")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Update now" }));
    const dialog = await screen.findByRole("dialog", { name: "The update conflicts with your commits" });
    expect(within(dialog).getByText("src/App.java")).toBeTruthy();
  });
});

describe("app previews and packages", () => {
  const PREVIEWS = { previewEnabled: true, containerRunning: true,
    previews: [{ previewId: "p1", port: 3000, state: "LOCALHOST_ONLY", hint: "Start the dev server with --host 0.0.0.0", requestCount: 4 }],
    listeningPorts: [{ port: 5173, localhostOnly: false }, { port: 3000, localhostOnly: true }] };
  const SECRET_URL = "https://p1.preview.example/__securedev/open?ticket=one-time";

  async function openPreviewTab(extra: Record<string, unknown> = {}) {
    const calls = openWorkspace({ extra: { [`GET ${WS}/previews`]: { status: 200, body: PREVIEWS }, ...extra } });
    const panel = await screen.findByRole("region", { name: "Workspace panel" });
    fireEvent.click(within(panel).getByRole("tab", { name: "Preview" }));
    await within(panel).findByText("Listening now");
    return { calls, panel };
  }

  it("opens a listening port in a new tab that gets the one-time address directly; the address is never shown", async () => {
    const tab = { opener: {} as unknown, location: { replace: vi.fn() }, close: vi.fn() };
    const open = vi.spyOn(window, "open").mockReturnValue(tab as unknown as Window);
    const { calls, panel } = await openPreviewTab({ [`POST ${WS}/previews`]: { status: 201, body: { previewId: "p2", port: 5173, previewUrl: SECRET_URL } } });
    fireEvent.click(within(panel).getByRole("button", { name: "Open port 5173" }));
    await waitFor(() => expect(tab.location.replace).toHaveBeenCalledWith(SECRET_URL));
    expect(open).toHaveBeenCalledWith("", "_blank");
    expect(tab.opener).toBeNull();
    expect(bodyOf("POST", `${WS}/previews`)).toEqual({ port: 5173 });
    expect(document.body.textContent).not.toContain("ticket");
    await waitFor(() => expect(calls.filter((call) => call === `GET ${WS}/previews`)).toHaveLength(2));
  });

  it("a blocked new tab is explained and nothing is opened on the server", async () => {
    vi.spyOn(window, "open").mockReturnValue(null);
    const { calls, panel } = await openPreviewTab();
    fireEvent.click(within(panel).getByRole("button", { name: "Open port 5173" }));
    expect(await within(panel).findByText(/blocked the new tab/)).toBeTruthy();
    expect(calls).not.toContain(`POST ${WS}/previews`);
  });

  it("shows each preview's state with the hint, closes one, and checks a typed port", async () => {
    const { calls, panel } = await openPreviewTab({ [`DELETE ${WS}/previews/3000`]: { status: 204 } });
    expect(within(panel).getByText("localhost only")).toBeTruthy();
    expect(within(panel).getByText("Start the dev server with --host 0.0.0.0")).toBeTruthy();
    expect(within(panel).getByRole("button", { name: "Open port 3000 (only on localhost)" })).toBeTruthy();
    fireEvent.click(within(panel).getByRole("button", { name: "Close preview on port 3000" }));
    await waitFor(() => expect(calls).toContain(`DELETE ${WS}/previews/3000`));
    fireEvent.change(within(panel).getByLabelText("Port"), { target: { value: "80" } });
    expect(within(panel).getByText("Use a port from 1024 to 65535.")).toBeTruthy();
    expect((within(panel).getByRole("button", { name: "Open preview" }) as HTMLButtonElement).disabled).toBe(true);
  });

  it("says so when the project has previews off", async () => {
    openWorkspace({ extra: { [`GET ${WS}/previews`]: { status: 200, body: { ...PREVIEWS, previewEnabled: false } } } });
    const panel = await screen.findByRole("region", { name: "Workspace panel" });
    fireEvent.click(within(panel).getByRole("tab", { name: "Preview" }));
    expect(await within(panel).findByText(/App preview is off for this project/)).toBeTruthy();
    expect(within(panel).queryByRole("button", { name: /Open port/ })).toBeNull();
  });

  it("audit.view holders see this workspace's package downloads; others get no Packages tab", async () => {
    openWorkspace({ permissions: ["audit.view", "project.code.write"], extra: { "GET /api/v1/projects/7/package-requests": { status: 200, body: [
      { workspaceId: "ws-1", githubLogin: "dev", ecosystem: "NPM", packageName: "react", packageVersion: "19.3.1", requestCount: 2, lastSeenAt: new Date().toISOString() },
      { workspaceId: "ws-other", githubLogin: "x", ecosystem: "NPM", packageName: "left-pad", packageVersion: "1.3.0", requestCount: 1, lastSeenAt: new Date().toISOString() },
    ] } } });
    const panel = await screen.findByRole("region", { name: "Workspace panel" });
    fireEvent.click(within(panel).getByRole("tab", { name: "Packages" }));
    expect(await within(panel).findByText("react")).toBeTruthy();
    expect(within(panel).queryByText("left-pad")).toBeNull();
    cleanup();
    openWorkspace();
    const otherPanel = await screen.findByRole("region", { name: "Workspace panel" });
    expect(within(otherPanel).queryByRole("tab", { name: "Packages" })).toBeNull();
  });

  it("the project page's Open workspace lands here", async () => {
    openWorkspace();
    await screen.findByRole("button", { name: "README.md" });
    cleanup();
    fakeApi({
      "/api/v1/me": { status: 200, body: meFor("DONE") },
      "/api/v1/auth/csrf": { status: 204 },
      "GET /api/v1/projects/7/overview": { status: 200, body: { project: homeProject({ workspaceStatus: "RUNNING" }), permissions: ["project.code.write"] } },
      "POST /api/v1/workspaces": { status: 200, body: { workspaceId: "ws-1", sharedProjectId: 7, githubRepoFullName: "acme/payflow", status: "READY" } },
      [`GET ${WS}/sync-status`]: { status: 200, body: { currentBranchName: "main", defaultBranchName: "main", commitsBehind: 0, uncommittedChangeCount: 0 } },
      [`GET ${WS}/anti-leak-policy`]: { status: 200, body: { copyLineLimit: 5, watermarkEnabled: true, watermarkText: "x" } },
      [`GET ${WS}/files`]: { status: 200, body: ROOT },
    });
    openPage("/projects/7");
    fireEvent.click(await screen.findByRole("link", { name: "Open workspace" }));
    expect(await screen.findByRole("button", { name: "README.md" })).toBeTruthy();
    expect(screen.getByRole("tree", { name: "Files" })).toBeTruthy();
  });
});

describe("autosave and the saved view", () => {
  const setDelays = (autosave: number, viewState: number) => {
    const delays = appConfig.workspace as { autosaveDelayMs: number; viewStateDelayMs: number };
    const previous = { autosave: delays.autosaveDelayMs, viewState: delays.viewStateDelayMs };
    delays.autosaveDelayMs = autosave;
    delays.viewStateDelayMs = viewState;
    return () => { delays.autosaveDelayMs = previous.autosave; delays.viewStateDelayMs = previous.viewState; };
  };
  const puts = (calls: string[]) => calls.filter((call) => call === `PUT ${content("src/App.java")}`).length;

  it("saves a moment after typing stops, once for a burst of edits, and shows Saving… then Saved", async () => {
    const restore = setDelays(40, 60_000);
    const calls = openWorkspace({ extra: { "GET /api/v1/me/editor-settings": { status: 200, body: { autosave: true } },
      [`PUT ${content("src/App.java")}`]: { status: 200, body: { ...APP, version: "v2" } } } });
    const editor = await openApp();
    for (const text of ["a", "ab", "abc"]) fireEvent.change(editor, { target: { value: text } });
    expect(puts(calls)).toBe(0);
    expect(await screen.findByText("Saved")).toBeTruthy();
    expect(puts(calls)).toBe(1);
    expect(bodyOf("PUT", content("src/App.java"))).toEqual({ content: "abc", expectedVersion: "v1" });
    expect(screen.queryByLabelText("unsaved")).toBeNull();
    restore();
  });

  it("never has two saves of a file in flight: edits during a save are saved right after it", async () => {
    const restore = setDelays(20, 60_000);
    let versions = 1;
    const calls = openWorkspace({ extra: { "GET /api/v1/me/editor-settings": { status: 200, body: { autosave: true } },
      [`PUT ${content("src/App.java")}`]: () => ({ status: 200, body: { ...APP, version: `v${++versions}` } }) } });
    const faked = globalThis.fetch;
    const held: (() => void)[] = [];
    vi.stubGlobal("fetch", vi.fn((input: RequestInfo | URL, init?: RequestInit) => init?.method === "PUT" && String(input).includes("/files/content")
      ? new Promise((resolve) => held.push(() => resolve(faked(input, init))))
      : faked(input, init)));
    const editor = await openApp();
    fireEvent.change(editor, { target: { value: "first" } });
    await waitFor(() => expect(held).toHaveLength(1));
    expect(screen.getByText("Saving…")).toBeTruthy();
    fireEvent.change(editor, { target: { value: "second" } });
    await new Promise((resolve) => setTimeout(resolve, 80));
    expect(held).toHaveLength(1); // still the one save in flight
    held[0]();
    await waitFor(() => expect(held).toHaveLength(2));
    held[1]();
    await waitFor(() => expect(puts(calls)).toBe(2));
    expect(bodyOf("PUT", content("src/App.java"))).toEqual({ content: "second", expectedVersion: "v2" });
    restore();
  });

  it("a conflict opens the dialog and autosave waits for the choice; a failed save offers Retry", async () => {
    const restore = setDelays(20, 60_000);
    let answer = 409;
    const calls = openWorkspace({ extra: { "GET /api/v1/me/editor-settings": { status: 200, body: { autosave: true } },
      [`PUT ${content("src/App.java")}`]: () => (answer === 409
        ? { status: 409, body: { status: 409, message: "File changed since you opened it" } }
        : answer === 500 ? { status: 500, body: { status: 500, message: "Could not save file" } } : { status: 200, body: { ...APP, version: "v9" } }) } });
    const editor = await openApp();
    fireEvent.change(editor, { target: { value: "mine" } });
    expect(await screen.findByRole("dialog", { name: "App.java changed elsewhere" })).toBeTruthy();
    fireEvent.change(editor, { target: { value: "mine, more" } });
    await new Promise((resolve) => setTimeout(resolve, 80));
    expect(puts(calls)).toBe(1); // nothing more while the conflict is open
    answer = 500;
    fireEvent.click(screen.getByRole("button", { name: "Keep my version" }));
    expect(await screen.findByText("Not saved")).toBeTruthy();
    answer = 200;
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByText("Saved")).toBeTruthy();
    restore();
  });

  it("with autosave off nothing saves by itself; the switch stores the choice on the server; Ctrl+S still saves", async () => {
    const restore = setDelays(20, 60_000);
    const calls = openWorkspace({ extra: {
      [`PUT ${content("src/App.java")}`]: { status: 200, body: { ...APP, version: "v2" } },
      "PUT /api/v1/me/editor-settings": { status: 200, body: { autosave: true } } } });
    const editor = await openApp();
    fireEvent.change(editor, { target: { value: "typed" } });
    await new Promise((resolve) => setTimeout(resolve, 80));
    expect(puts(calls)).toBe(0);
    ctrl("s");
    await waitFor(() => expect(puts(calls)).toBe(1));
    fireEvent.click(screen.getByRole("button", { name: "Turn autosave on" }));
    await waitFor(() => expect(bodyOf("PUT", "/api/v1/me/editor-settings")).toEqual({ autosave: true }));
    expect(screen.getByRole("button", { name: "Turn autosave off" })).toBeTruthy();
    restore();
  });

  it("restores the tabs, the active file and the panels after a reload; a file that is gone is dropped quietly", async () => {
    openWorkspace({ extra: {
      [`GET ${WS}/view-state`]: { status: 200, body: { tabs: [
        { path: "src/Gone.java", line: 1, column: 1, scrollTop: 0 }, { path: "src/App.java", line: 4, column: 2, scrollTop: 30 }],
        activePath: "src/App.java", panel: { sidebar: "changes", bottomTab: "setup", bottomHidden: false } } },
      [`GET ${content("src/Gone.java")}`]: { status: 404, body: { status: 404, message: "Path not found" } },
      [`GET ${WS}/changes`]: { status: 200, body: [] },
    } });
    expect(await screen.findByLabelText("Editor src/App.java")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Close Gone.java" })).toBeNull();
    expect(screen.queryByText("Path not found")).toBeNull();
    expect(screen.getByRole("tab", { name: /Changes/ }).getAttribute("aria-selected")).toBe("true");
    const panel = screen.getByRole("region", { name: "Workspace panel" });
    expect(within(panel).getByRole("tab", { name: "Setup" }).getAttribute("aria-selected")).toBe("true");
  });

  it("stores the open tabs (paths and positions only) a moment after they change", async () => {
    const restore = setDelays(60_000, 30);
    const calls = openWorkspace();
    await openApp();
    await waitFor(() => expect(calls).toContain(`PUT ${WS}/view-state`));
    await waitFor(() => expect(bodyOf("PUT", `${WS}/view-state`)).toEqual({
      tabs: [{ path: "src/App.java", line: 1, column: 1, scrollTop: 0 }], activePath: "src/App.java",
      panel: { sidebar: "files", bottomTab: "terminal", bottomHidden: false } }));
    expect(JSON.stringify(bodyOf("PUT", `${WS}/view-state`))).not.toContain("class App");
    restore();
  });
});

describe("the anti-leak policy", () => {
  it("is read again when the window gets focus, so a new copy limit applies without a reload", async () => {
    let limit = 5;
    openWorkspace({ extra: { [`GET ${WS}/anti-leak-policy`]: () => ({ status: 200, body: { copyLineLimit: limit, watermarkEnabled: true, watermarkText: "x" } }),
      [`POST ${WS}/security-events`]: { status: 202 } } });
    await openApp();
    limit = 0;
    fireEvent.focus(window);
    await new Promise((resolve) => setTimeout(resolve, 20));
    fireEvent.click(screen.getByRole("button", { name: "Copy too much" }));
    expect(await screen.findByText("Copying is turned off for this project.")).toBeTruthy();
  });
});

describe("the test gate (Feature T)", () => {
  async function openChangesTab(extra: Record<string, unknown>) {
    const calls = openWorkspace({ extra: { [`GET ${WS}/changes`]: { status: 200, body: [] }, ...extra } });
    fireEvent.click(await screen.findByRole("tab", { name: "Changes" }));
    return calls;
  }

  it("blocks Push with the server's reason; Test and push runs the tests and pushes only when they pass", async () => {
    let status = "RUNNING";
    const calls = await openChangesTab({
      [`GET ${WS}/test-runs`]: () => ({ status: 200, body: testRuns({ verdict: status === "PASSED" ? "PASSED" : "NONE" }) }),
      [`POST ${WS}/test-runs`]: { status: 202, body: testRun("RUNNING") },
      [`GET ${WS}/test-runs/5`]: () => { status = "PASSED"; return { status: 200, body: testRun("PASSED") }; },
      [`POST ${WS}/push`]: { status: 200, body: { branchName: "fix/login", commitSha: "abc" } },
    });
    expect(await screen.findByText("Run the tests for this commit first")).toBeTruthy();
    expect((screen.getByRole("button", { name: "Push" }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByRole("button", { name: "Open pull request" }) as HTMLButtonElement).disabled).toBe(true);
    expect(screen.queryByRole("button", { name: "Push without passing tests…" })).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Test and push" }));
    expect(await screen.findByText("Tests passed. Pushed fix/login to GitHub.", undefined, { timeout: 4000 })).toBeTruthy();
    expect(calls.filter((call) => call === `POST ${WS}/push`)).toHaveLength(1);
    expect(bodyOf("POST", `${WS}/push`)).toEqual({});
  });

  it("failing tests push nothing; Ctrl/Cmd+Enter in the panel starts Test and push", async () => {
    const calls = await openChangesTab({
      [`GET ${WS}/test-runs`]: { status: 200, body: testRuns({ verdict: "FAILED" }) },
      [`POST ${WS}/test-runs`]: { status: 202, body: testRun("FAILED", { failedCommandNumber: 2, exitCode: 1 }) },
    });
    const message = await screen.findByLabelText("Commit message");
    fireEvent.keyDown(message, { key: "Enter", metaKey: true });
    expect(await screen.findByText("The tests did not pass, so nothing was pushed. See the Tests tab.")).toBeTruthy();
    expect(calls).not.toContain(`POST ${WS}/push`);
  });

  it("with project.tests.bypass: push and pull request without passing tests ask for the reason", async () => {
    await openChangesTab({
      [`GET ${WS}/test-runs`]: { status: 200, body: testRuns({ verdict: "FAILED", canBypass: true }) },
      [`POST ${WS}/push`]: { status: 200, body: { branchName: "fix/login", commitSha: "abc" } },
      [`POST ${WS}/pull-requests`]: { status: 201, body: { pullRequestNumber: 3, pullRequestUrl: "https://github.com/acme/payflow/pull/3",
        headBranchName: "fix/login", baseBranchName: "main" } },
    });
    expect(await screen.findByText("Tests failed for this commit")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Push without passing tests…" }));
    const dialog = await screen.findByRole("dialog", { name: "Push without passing tests" });
    fireEvent.change(within(dialog).getByLabelText(/Why does this go out without passing tests/), { target: { value: "prod is down" } });
    fireEvent.click(within(dialog).getByRole("button", { name: "Push anyway" }));
    expect(await screen.findByText("Pushed fix/login to GitHub.")).toBeTruthy();
    expect(bodyOf("POST", `${WS}/push`)).toEqual({ bypassReason: "prod is down" });

    fireEvent.click(screen.getByRole("button", { name: "Open pull request" }));
    const prDialog = await screen.findByRole("dialog", { name: "Open a pull request" });
    fireEvent.change(within(prDialog).getByLabelText("Title"), { target: { value: "Fix" } });
    expect((within(prDialog).getByRole("button", { name: "Open pull request" }) as HTMLButtonElement).disabled).toBe(true);
    fireEvent.change(within(prDialog).getByLabelText(/Why without passing tests/), { target: { value: "hotfix" } });
    fireEvent.click(within(prDialog).getByRole("button", { name: "Open pull request" }));
    expect(await screen.findByText(/Pull request #3 opened/)).toBeTruthy();
    expect(bodyOf("POST", `${WS}/pull-requests`)).toEqual({ title: "Fix", body: "", bypassReason: "hotfix" });
  });

  it("the Tests tab: run tests, the runs per commit, the log (copy limit), a missing tool", async () => {
    let started = false;
    const runs = () => (started ? [testRun("PASSED", { durationSeconds: 4 }),
      testRun("FAILED", { runId: 4, missingTool: "cargo", failureReason: "MISSING_TOOL", commitSha: "0ld0000aaa" })]
      : [testRun("FAILED", { runId: 4, missingTool: "cargo", failureReason: "MISSING_TOOL", commitSha: "0ld0000aaa" })]);
    const calls = openWorkspace({ extra: {
      [`GET ${WS}/test-runs`]: () => ({ status: 200, body: testRuns({ verdict: started ? "PASSED" : "NONE", runs: runs() }) }),
      [`POST ${WS}/test-runs`]: () => { started = true; return { status: 202, body: testRun("RUNNING") }; },
      [`GET ${WS}/test-runs/5`]: { status: 200, body: testRun("PASSED", { log: "line 1\nline 2\nline 3\nline 4\nline 5\nline 6\nline 7\n" }) },
      [`GET ${WS}/test-runs/4`]: { status: 200, body: testRun("FAILED", { runId: 4, log: "cargo is not available in this workspace." }) },
      [`POST ${WS}/security-events`]: { status: 202 },
    } });
    const panel = await screen.findByRole("region", { name: "Workspace panel" });
    fireEvent.click(within(panel).getByRole("tab", { name: "Tests" }));
    expect(await within(panel).findByText("cargo is missing in this workspace")).toBeTruthy();
    expect(within(panel).getByText("Test gate: required")).toBeTruthy();
    fireEvent.click(within(panel).getByRole("button", { name: "Run tests" }));
    await waitFor(() => expect(calls).toContain(`POST ${WS}/test-runs`));
    const log = await within(panel).findByLabelText("Show the run on abc1234 (passed)", { selector: "pre" });
    expect(log.textContent).toContain("line 7");
    expect(within(panel).getByText("Current commit abc1234: tests passed")).toBeTruthy();
    // Copying 6+ lines of a log is refused like everywhere else (limit 5).
    window.getSelection()?.selectAllChildren(log);
    fireEvent.copy(log);
    expect(await screen.findByText("You can copy at most 5 lines at a time in this project.")).toBeTruthy();
  });

  it("no confirmed test commands: the Tests tab says so and Test and push is not offered", async () => {
    await openChangesTab({});
    expect(await screen.findByText("No changes. Edit a file and save it to see it here.")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Test and push" })).toBeNull();
    const panel = screen.getByRole("region", { name: "Workspace panel" });
    fireEvent.click(within(panel).getByRole("tab", { name: "Tests" }));
    expect(await within(panel).findByText(/no confirmed test commands yet/)).toBeTruthy();
  });
});

