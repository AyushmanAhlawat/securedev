import { useCallback, useEffect, useRef, useState } from "react";
import { workspaceApi, type PanelLayout } from "@/api/workspace";
import type { EditorPosition } from "@/components/workspace/code-editor";
import { appConfig } from "@/config";
import type { OpenFile } from "@/lib/use-open-files";

const MAX_STORED_TABS = 30;
const START = { line: 1, column: 1, scrollTop: 0 };

/**
 * Where the member left off in this workspace, kept on the server (paths and positions only, never content):
 * restored once on load — files that are gone or out of reach are dropped quietly — then stored a moment after it
 * last changed. Nothing is stored before the restore finished, so a reload never wipes it.
 */
export function useWorkspaceViewState(workspaceId: string, tabs: {
  files: OpenFile[];
  activePath: string | null;
  open: (path: string, options?: { quiet?: boolean }) => Promise<boolean>;
  setActivePath: (path: string | null) => void;
}, defaults: PanelLayout) {
  const [panel, setPanel] = useState<PanelLayout>(defaults);
  const [initialPositions, setInitialPositions] = useState<Record<string, EditorPosition>>({});
  const [restored, setRestored] = useState(false);
  const [positionsChanged, setPositionsChanged] = useState(0);
  const positions = useRef<Record<string, EditorPosition>>({});
  const { open, setActivePath } = tabs;

  useEffect(() => {
    let current = true;
    (async () => {
      try {
        const saved = await workspaceApi.viewState(workspaceId);
        if (!current) return;
        if (saved.panel) setPanel((layout) => ({ ...layout, ...saved.panel }));
        const restoredPositions = Object.fromEntries(saved.tabs.map((tab) =>
          [tab.path, { line: tab.line, column: tab.column, scrollTop: tab.scrollTop }]));
        positions.current = restoredPositions;
        setInitialPositions(restoredPositions);
        const opened: string[] = [];
        for (const tab of saved.tabs) {
          if (!current) return;
          if (await open(tab.path, { quiet: true })) opened.push(tab.path);
        }
        if (current) setActivePath(saved.activePath && opened.includes(saved.activePath) ? saved.activePath : opened.at(-1) ?? null);
      } catch {
        // Nothing stored, or not readable: start with an empty view.
      } finally {
        if (current) setRestored(true);
      }
    })();
    return () => {
      current = false;
    };
  }, [workspaceId, open, setActivePath]);

  const readyPaths = tabs.files.filter((file) => file.status === "ready").map((file) => file.path);
  const readyKey = readyPaths.join("\n");
  const activePath = tabs.activePath && readyPaths.includes(tabs.activePath) ? tabs.activePath : null;

  useEffect(() => {
    if (!restored) return;
    const timer = setTimeout(() => {
      const paths = readyKey ? readyKey.split("\n").slice(0, MAX_STORED_TABS) : [];
      workspaceApi.saveViewState(workspaceId, {
        tabs: paths.map((path) => ({ path, ...(positions.current[path] ?? START) })),
        activePath: activePath && paths.includes(activePath) ? activePath : null,
        panel,
      }).catch(() => undefined);
    }, appConfig.workspace.viewStateDelayMs);
    return () => clearTimeout(timer);
  }, [restored, workspaceId, readyKey, activePath, panel, positionsChanged]);

  const reportPosition = useCallback((path: string, position: EditorPosition) => {
    positions.current = { ...positions.current, [path]: position };
    setPositionsChanged((value) => value + 1);
  }, []);

  return { panel, setPanel, initialPositions, reportPosition, restored };
}
