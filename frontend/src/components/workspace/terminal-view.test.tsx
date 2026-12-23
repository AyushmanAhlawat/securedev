import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import TerminalView from "@/components/workspace/terminal-view";
import { fakeApi } from "@/test/fake-api";

// xterm draws on a canvas jsdom lacks: a stand-in records what it was given.
const written: string[] = [];
vi.mock("@xterm/xterm", () => ({
  Terminal: class {
    cols = 80;
    rows = 24;
    loadAddon() {}
    open() {}
    focus() {}
    dispose() {}
    getSelection() { return ""; }
    write(data: Uint8Array) { written.push(new TextDecoder().decode(data)); }
    onData() { return { dispose() {} }; }
    onResize() { return { dispose() {} }; }
  },
}));
vi.mock("@xterm/addon-fit", () => ({ FitAddon: class { fit() {} } }));

const sockets: { url: string; onopen?: () => void; onclose?: (event: { reason: string; code: number }) => void;
  onmessage?: (event: { data: unknown }) => void }[] = [];
class FakeSocket {
  static readonly OPEN = 1;
  readyState = 0;
  binaryType = "";
  onopen?: () => void;
  onclose?: (event: { reason: string; code: number }) => void;
  onmessage?: (event: { data: unknown }) => void;
  constructor(readonly url: string) { sockets.push(this); }
  send() {}
  close() {}
}

beforeEach(() => {
  written.length = 0;
  sockets.length = 0;
  vi.stubGlobal("WebSocket", FakeSocket);
  vi.stubGlobal("ResizeObserver", class { observe() {} disconnect() {} });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const COPY = { connecting: "Connecting…", closed: (reason: string) => `The terminal closed: ${reason || "the connection ended"}.`, reconnect: "Reconnect" };

describe("a terminal tab", () => {
  it("shows output, the server's close reason, and reconnects with a new ticket", async () => {
    let tickets = 0;
    const calls = fakeApi({ "/api/v1/auth/csrf": { status: 204 },
      "POST /api/v1/workspaces/ws-1/terminal-sessions": () => ({ status: 201, body: { ticket: `ticket-${++tickets}`, expiresInSeconds: 30 } }) });
    render(<TerminalView workspaceId="ws-1" visible copyLineLimit={5} onCopyBlocked={() => {}} copy={COPY} />);
    expect(screen.getByText("Connecting…")).toBeTruthy();
    await waitFor(() => expect(sockets).toHaveLength(1));
    sockets[0].onopen?.();
    await waitFor(() => expect(screen.queryByText("Connecting…")).toBeNull());
    sockets[0].onmessage?.({ data: new TextEncoder().encode("$ ").buffer });
    expect(written).toEqual(["$ "]);

    sockets[0].onclose?.({ reason: "Project access removed", code: 1008 });
    expect(await screen.findByText("The terminal closed: Project access removed.")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Reconnect" }));
    await waitFor(() => expect(sockets).toHaveLength(2));
    expect(sockets[1].url).toContain("ticket=ticket-2");
    expect(calls.filter((call) => call === "POST /api/v1/workspaces/ws-1/terminal-sessions")).toHaveLength(2);
  });

  it("a refused ticket shows the server's answer", async () => {
    fakeApi({ "/api/v1/auth/csrf": { status: 204 },
      "POST /api/v1/workspaces/ws-1/terminal-sessions": { status: 403, body: { status: 403, message: "Your role can view this project but not change it" } } });
    render(<TerminalView workspaceId="ws-1" visible copyLineLimit={5} onCopyBlocked={() => {}} copy={COPY} />);
    expect(await screen.findByText("Your role can view this project but not change it")).toBeTruthy();
    expect(sockets).toHaveLength(0);
  });
});
