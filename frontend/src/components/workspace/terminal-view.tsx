import { useEffect, useRef, useState } from "react";
import { Terminal } from "@xterm/xterm";
import { FitAddon } from "@xterm/addon-fit";
import "@xterm/xterm/css/xterm.css";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Button } from "@/components/ui/button";
import { guardCopies } from "@/lib/copy-guard";
import { openTerminal, type TerminalConnection } from "@/lib/terminal-connection";

export type TerminalViewProps = {
  workspaceId: string;
  /** Hidden tabs stay connected; the visible one is fitted to its box. */
  visible: boolean;
  copyLineLimit: number;
  onCopyBlocked: () => void;
  copy: { connecting: string; closed: (reason: string) => string; reconnect: string };
};

type Status = { kind: "connecting" } | { kind: "open" } | { kind: "closed"; reason: string } | { kind: "failed"; failure: unknown };

/** One shell in the workspace container (xterm.js, bundled locally). Output stays in this terminal only. */
export default function TerminalView({ workspaceId, visible, copyLineLimit, onCopyBlocked, copy }: TerminalViewProps) {
  const box = useRef<HTMLDivElement>(null);
  const terminal = useRef<Terminal | null>(null);
  const fit = useRef<FitAddon | null>(null);
  const latest = useRef({ copyLineLimit, onCopyBlocked });
  const [status, setStatus] = useState<Status>({ kind: "connecting" });
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    latest.current = { copyLineLimit, onCopyBlocked };
  });

  useEffect(() => {
    const created = new Terminal({ cursorBlink: true, fontSize: 13, scrollback: 5000, rightClickSelectsWord: false });
    const fitAddon = new FitAddon();
    created.loadAddon(fitAddon);
    created.open(box.current!);
    terminal.current = created;
    fit.current = fitAddon;
    const stopGuard = guardCopies(box.current!, () => created.getSelection(), () => latest.current.copyLineLimit,
      () => latest.current.onCopyBlocked());
    const observer = new ResizeObserver(() => {
      if (box.current && box.current.offsetWidth > 0) fitAddon.fit();
    });
    observer.observe(box.current!);
    return () => {
      observer.disconnect();
      stopGuard();
      created.dispose();
    };
  }, []);

  useEffect(() => {
    const created = terminal.current!;
    let connection: TerminalConnection | null = null;
    let current = true;
    openTerminal(workspaceId, {
      onOpen: () => current && setStatus({ kind: "open" }),
      onOutput: (bytes) => created.write(bytes),
      onClosed: (reason) => current && setStatus({ kind: "closed", reason }),
    }).then((opened) => {
      if (!current) return opened.close();
      connection = opened;
      opened.resize(created.cols, created.rows);
    }).catch((failure: unknown) => current && setStatus({ kind: "failed", failure }));
    const input = created.onData((data) => connection?.send(data));
    const resize = created.onResize(({ cols, rows }) => connection?.resize(cols, rows));
    return () => {
      current = false;
      input.dispose();
      resize.dispose();
      connection?.close();
    };
  }, [workspaceId, attempt]);

  useEffect(() => {
    if (visible) {
      fit.current?.fit();
      terminal.current?.focus();
    }
  }, [visible]);

  return (
    <div className="flex h-full flex-col">
      {status.kind !== "open" && (
        <div className="flex flex-wrap items-center gap-3 border-b border-line px-3 py-1.5 text-xs" role="status">
          {status.kind === "connecting" && <span className="text-muted">{copy.connecting}</span>}
          {status.kind === "closed" && <span className="text-warn">{copy.closed(status.reason)}</span>}
          {status.kind === "failed" && <ApiErrorNotice error={status.failure} />}
          {(status.kind === "closed" || status.kind === "failed") && (
            <Button size="sm" variant="outline" onClick={() => { setStatus({ kind: "connecting" }); setAttempt((value) => value + 1); }}>{copy.reconnect}</Button>
          )}
        </div>
      )}
      <div ref={box} className="min-h-0 flex-1 bg-black p-1" data-testid="terminal" />
    </div>
  );
}
