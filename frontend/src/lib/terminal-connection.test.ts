import { afterEach, describe, expect, it, vi } from "vitest";
import { openTerminal, terminalSocketUrl } from "@/lib/terminal-connection";
import { fakeApi } from "@/test/fake-api";

/** A WebSocket stand-in: records what is sent; the test opens, sends output and closes it. */
class FakeSocket {
  static readonly OPEN = 1;
  readyState = 0;
  binaryType = "blob";
  sent: (string | Uint8Array)[] = [];
  closedWith: number | null = null;
  onopen: (() => void) | null = null;
  onmessage: ((event: { data: unknown }) => void) | null = null;
  onclose: ((event: { reason: string; code: number }) => void) | null = null;
  constructor(readonly url: string) {}
  send(data: string | Uint8Array) { this.sent.push(data); }
  close(code: number) { this.closedWith = code; }
  open() { this.readyState = 1; this.onopen?.(); }
}

afterEach(() => vi.unstubAllGlobals());

async function connect() {
  vi.stubGlobal("WebSocket", FakeSocket);
  fakeApi({ "/api/v1/auth/csrf": { status: 204 },
    "POST /api/v1/workspaces/ws-1/terminal-sessions": { status: 201, body: { ticket: "t/1+x", expiresInSeconds: 30 } } });
  const events: string[] = [];
  const output: string[] = [];
  let socket: FakeSocket | null = null;
  const connection = await openTerminal("ws-1", {
    onOpen: () => events.push("open"),
    onOutput: (bytes) => output.push(new TextDecoder().decode(bytes)),
    onClosed: (reason, code) => events.push(`closed ${code} ${reason}`),
  }, (url) => (socket = new FakeSocket(url)) as unknown as WebSocket);
  return { connection, socket: socket! as FakeSocket, events, output };
}

describe("the terminal connection", () => {
  it("uses this origin's WebSocket path with the ticket (wss on https)", () => {
    expect(terminalSocketUrl("a b", { protocol: "http:", host: "localhost:5173" })).toBe("ws://localhost:5173/api/v1/terminal/ws?ticket=a%20b");
    expect(terminalSocketUrl("t", { protocol: "https:", host: "app.example" })).toBe("wss://app.example/api/v1/terminal/ws?ticket=t");
  });

  it("sends the size once open, keystrokes as binary and resizes as the one text message", async () => {
    const { connection, socket, events, output } = await connect();
    expect(socket.url).toContain("ticket=t%2F1%2Bx");
    expect(socket.binaryType).toBe("arraybuffer");
    connection.resize(100, 30);
    connection.send("early");
    expect(socket.sent).toEqual([]);
    socket.open();
    expect(events).toEqual(["open"]);
    expect(socket.sent).toEqual([JSON.stringify({ type: "resize", cols: 100, rows: 30 })]);
    connection.send("ls\r");
    expect(new TextDecoder().decode(socket.sent[1] as Uint8Array)).toBe("ls\r");
    connection.resize(120, 40);
    expect(socket.sent[2]).toBe(JSON.stringify({ type: "resize", cols: 120, rows: 40 }));
    socket.onmessage?.({ data: new TextEncoder().encode("$ ").buffer });
    socket.onmessage?.({ data: "ignored text" });
    expect(output).toEqual(["$ "]);
  });

  it("passes on the server's close reason, and closing it ourselves is not reported as a drop", async () => {
    const first = await connect();
    first.socket.open();
    first.socket.onclose?.({ reason: "Project access removed", code: 1008 });
    expect(first.events).toEqual(["open", "closed 1008 Project access removed"]);

    const second = await connect();
    second.socket.open();
    second.connection.close();
    expect(second.socket.closedWith).toBe(1000);
    expect(second.socket.onclose).toBeNull();
  });
});
