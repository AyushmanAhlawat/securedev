import { workspaceApi } from "@/api/workspace";
import { appConfig } from "@/config";

export type TerminalHandlers = {
  onOpen: () => void;
  onOutput: (bytes: Uint8Array) => void;
  /** The server's close reason (e.g. "Project access removed"), or "" when it gave none. */
  onClosed: (reason: string, code: number) => void;
};

export type TerminalConnection = {
  send: (input: string) => void;
  resize: (columns: number, rows: number) => void;
  close: () => void;
};

/** The terminal WebSocket on this page's own origin (wss on https); the ticket is the only credential. */
export function terminalSocketUrl(ticket: string, location: Pick<Location, "protocol" | "host"> = window.location) {
  const scheme = location.protocol === "https:" ? "wss" : "ws";
  return `${scheme}://${location.host}${appConfig.workspace.terminalSocketPath}?ticket=${encodeURIComponent(ticket)}`;
}

/**
 * Opens one terminal: a fresh one-time ticket, then the WebSocket. Keystrokes go as binary frames; the only text
 * frame is {"type":"resize","cols","rows"} (the last size is sent once the socket is open).
 *
 * @throws ApiError when the ticket is refused (e.g. a read-only role, or the workspace is not ready)
 */
export async function openTerminal(workspaceId: string, handlers: TerminalHandlers,
                                   createSocket: (url: string) => WebSocket = (url) => new WebSocket(url)): Promise<TerminalConnection> {
  const { ticket } = await workspaceApi.terminalTicket(workspaceId);
  const socket = createSocket(terminalSocketUrl(ticket));
  socket.binaryType = "arraybuffer";
  const encoder = new TextEncoder();
  let pendingSize: [number, number] | null = null;
  const sendSize = (columns: number, rows: number) =>
    socket.send(JSON.stringify({ type: "resize", cols: columns, rows }));

  socket.onopen = () => {
    if (pendingSize) sendSize(...pendingSize);
    handlers.onOpen();
  };
  socket.onmessage = (event: MessageEvent) => {
    // Binary frames only (binaryType is arraybuffer); a text frame is never terminal output.
    if (typeof event.data !== "string") handlers.onOutput(new Uint8Array(event.data as ArrayBuffer));
  };
  socket.onclose = (event: CloseEvent) => handlers.onClosed(event.reason, event.code);

  return {
    send: (input) => {
      if (socket.readyState === WebSocket.OPEN) socket.send(encoder.encode(input));
    },
    resize: (columns, rows) => {
      pendingSize = [columns, rows];
      if (socket.readyState === WebSocket.OPEN) sendSize(columns, rows);
    },
    close: () => {
      socket.onclose = null;
      socket.close(1000);
    },
  };
}
