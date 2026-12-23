import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";
import { cleanup, fireEvent, screen, waitFor } from "@testing-library/react";
import { bodyOf, fakeApi, homeProject, meFor } from "@/test/fake-api";
import { openPage } from "@/test/open-page";

// The REAL Monaco editor (only its web workers and xterm are stood in for): typing and saving end to end.
vi.mock("monaco-editor/editor/editor.worker.js?worker", () => ({ default: class {} }));
vi.mock("monaco-editor/language/css/css.worker.js?worker", () => ({ default: class {} }));
vi.mock("monaco-editor/language/html/html.worker.js?worker", () => ({ default: class {} }));
vi.mock("monaco-editor/language/json/json.worker.js?worker", () => ({ default: class {} }));
vi.mock("monaco-editor/language/typescript/ts.worker.js?worker", () => ({ default: class {} }));
vi.mock("@/components/workspace/terminal-view", () => ({ default: () => <div /> }));

beforeAll(() => {
  Object.defineProperty(window, "matchMedia", { configurable: true,
    value: () => ({ matches: false, addEventListener() {}, removeEventListener() {}, addListener() {}, removeListener() {} }) });
  vi.stubGlobal("ResizeObserver", class { observe() {} disconnect() {} unobserve() {} });
  vi.stubGlobal("CSS", { escape: (value: string) => value, supports: () => false });
  // jsdom has no canvas; Monaco only paints decorations on it.
  const noOp = () => undefined;
  const context = new Proxy({}, { get: (_, name) => (name === "measureText" ? () => ({ width: 0 }) : noOp) });
  HTMLCanvasElement.prototype.getContext = (() => context) as unknown as typeof HTMLCanvasElement.prototype.getContext;
});
afterEach(cleanup);

const WS = "/api/v1/workspaces/ws-1";
const content = (path: string) => `${WS}/files/content?path=${encodeURIComponent(path)}`;
const APP = { path: "src/App.java", content: "class App {}\n", sizeBytes: 13, lastModified: "2026-12-23T10:00:00Z", version: "v1" };

async function editor(text = APP.content) {
  const { monaco } = await import("@/lib/monaco-setup");
  await waitFor(() => expect(monaco.editor.getEditors().some((candidate) => candidate.getModel()?.getValue() === text)).toBe(true));
  return monaco.editor.getEditors().find((candidate) => candidate.getModel()?.getValue() === text)!;
}

async function openApp() {
  fireEvent.click(await screen.findByRole("button", { name: "src" }));
  fireEvent.click(await screen.findByRole("button", { name: "App.java" }));
}

/**
 * A cut as the browser sends it to Monaco's input (Ctrl/Cmd+X). Returns what Monaco put on the clipboard: Monaco
 * fills it (and then deletes the selection) only when the event reaches it.
 */
function cut(real: { getContainerDomNode: () => HTMLElement }) {
  const input = real.getContainerDomNode().querySelector("textarea")!;
  const event = new Event("cut", { bubbles: true, cancelable: true });
  const clipboard = new Map<string, string>();
  Object.defineProperty(event, "clipboardData", { value: { setData: (type: string, value: string) => clipboard.set(type, value),
    getData: (type: string) => clipboard.get(type) ?? "", types: [] } });
  input.dispatchEvent(event);
  return clipboard.get("text/plain") ?? "";
}

function openWithLimit(copyLineLimit: number, text = APP.content) {
  const file = { ...APP, content: text };
  const calls = fakeApi({
      "/api/v1/me": { status: 200, body: meFor("DONE") },
      "/api/v1/auth/csrf": { status: 204 },
      "GET /api/v1/projects/7/overview": { status: 200, body: { project: homeProject({ workspaceStatus: "RUNNING" }), permissions: ["project.code.write"] } },
      "POST /api/v1/workspaces": { status: 200, body: { workspaceId: "ws-1", sharedProjectId: 7, githubRepoFullName: "acme/payflow", status: "READY" } },
      [`GET ${WS}/sync-status`]: { status: 200, body: { currentBranchName: "main", defaultBranchName: "main", commitsBehind: 0, uncommittedChangeCount: 0 } },
      [`GET ${WS}/anti-leak-policy`]: { status: 200, body: { copyLineLimit, watermarkEnabled: true, watermarkText: "x" } },
      [`GET ${WS}/files`]: { status: 200, body: [{ name: "src", type: "DIRECTORY", path: "src" }] },
      [`GET ${WS}/files?path=src`]: { status: 200, body: [{ name: "App.java", type: "FILE", path: "src/App.java" }] },
      [`GET ${content("src/App.java")}`]: { status: 200, body: file },
      [`PUT ${content("src/App.java")}`]: { status: 200, body: { ...APP, version: "v2" } },
      [`GET ${WS}/services-status`]: { status: 200, body: { services: [] } },
      [`GET ${WS}/view-state`]: { status: 200, body: { tabs: [], activePath: null, panel: null } },
      [`PUT ${WS}/view-state`]: { status: 200, body: {} },
      "GET /api/v1/me/editor-settings": { status: 200, body: { autosave: false } },
      [`POST ${WS}/security-events`]: { status: 202 },
  });
  openPage("/workspace/7");
  return calls;
}

describe("the real editor", { timeout: 30_000 }, () => {
  it("typing in Monaco and pressing Cmd+S saves what was typed", async () => {
    const calls = openWithLimit(5);
    fireEvent.click(await screen.findByRole("button", { name: "src" }));
    fireEvent.click(await screen.findByRole("button", { name: "App.java" }));
    const real = await editor();
    real.setPosition({ lineNumber: 1, column: 1 });
    real.trigger("keyboard", "type", { text: "// edited\n" });
    expect(real.getModel()!.getValue()).toBe("// edited\nclass App {}\n");
    await waitFor(() => expect(screen.getByLabelText("unsaved")).toBeTruthy());
    fireEvent.keyDown(window, { key: "s", metaKey: true });
    await waitFor(() => expect(calls).toContain(`PUT ${content("src/App.java")}`));
    expect(bodyOf("PUT", content("src/App.java"))).toEqual({ content: "// edited\nclass App {}\n", expectedVersion: "v1" });
  });

  it("a cut over the copy limit never reaches the editor (nothing copied or removed) and says why; within the limit it does", async () => {
    const text = "one\ntwo\nthree\nfour\n";
    const calls = openWithLimit(2, text);
    await openApp();
    const real = await editor(text);
    real.setSelection({ startLineNumber: 1, startColumn: 1, endLineNumber: 3, endColumn: 6 });
    expect(cut(real)).toBe(""); // stopped before the editor: nothing copied, nothing removed
    expect(real.getModel()!.getValue()).toBe(text);
    expect(await screen.findByText("You can copy at most 2 lines at a time in this project.")).toBeTruthy();
    await waitFor(() => expect(calls).toContain(`POST ${WS}/security-events`));

    real.setSelection({ startLineNumber: 4, startColumn: 1, endLineNumber: 4, endColumn: 5 });
    expect(cut(real)).toBe("four"); // within the limit the editor gets the cut
  });

  it("select all and delete stays normal editing, and undo brings it back", async () => {
    openWithLimit(2);
    await openApp();
    const real = await editor();
    real.focus();
    real.trigger("keyboard", "editor.action.selectAll", null);
    real.trigger("keyboard", "deleteLeft", null);
    expect(real.getModel()!.getValue()).toBe("");
    real.trigger("keyboard", "undo", null);
    expect(real.getModel()!.getValue()).toBe(APP.content);
  });
});
