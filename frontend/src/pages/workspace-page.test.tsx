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

function openWorkspace({ me = meFor("DONE"), permissions = ["project.code.write"], project = {}, extra = {} as Record<string, unknown>,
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
    expect(screen.getByTestId("watermark").textContent).toContain("Dana Owner · Demo Company · ");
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
