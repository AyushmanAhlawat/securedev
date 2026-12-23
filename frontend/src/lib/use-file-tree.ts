import { useCallback, useEffect, useMemo, useState } from "react";
import { workspaceApi, type FileEntry } from "@/api/workspace";

export type FolderState = { status: "loading" } | { status: "ready"; entries: FileEntry[] } | { status: "failed"; failure: unknown };

/** The folder a path is in ("" = the workspace folder). */
export function parentOf(path: string) {
  return path.includes("/") ? path.slice(0, path.lastIndexOf("/")) : "";
}

function sorted(entries: FileEntry[]) {
  return [...entries].sort((a, b) => (a.type === b.type ? a.name.localeCompare(b.name) : a.type === "DIRECTORY" ? -1 : 1));
}

/**
 * The explorer's data: folders are listed only when opened (the server shows only what the member may see and never
 * hidden names); refresh(folder) after a change there.
 */
export function useFileTree(workspaceId: string | null) {
  const [folders, setFolders] = useState<Record<string, FolderState>>({});
  const [expanded, setExpanded] = useState<Set<string>>(() => new Set([""]));

  const load = useCallback(async (folder: string) => {
    if (!workspaceId) return;
    setFolders((current) => ({ ...current, [folder]: current[folder]?.status === "ready" ? current[folder] : { status: "loading" } }));
    try {
      const entries = sorted(await workspaceApi.list(workspaceId, folder));
      setFolders((current) => ({ ...current, [folder]: { status: "ready", entries } }));
    } catch (failure) {
      setFolders((current) => ({ ...current, [folder]: { status: "failed", failure } }));
    }
  }, [workspaceId]);

  useEffect(() => {
    if (workspaceId) void load("");
  }, [workspaceId, load]);

  const toggle = useCallback((folder: string) => {
    setExpanded((current) => {
      const next = new Set(current);
      if (next.has(folder)) next.delete(folder);
      else next.add(folder);
      return next;
    });
    if (!folders[folder]) void load(folder);
  }, [folders, load]);

  const expand = useCallback((folder: string) => {
    setExpanded((current) => new Set(current).add(folder));
  }, []);

  /** Names of files in the folders listed so far (for quick open). */
  const knownFiles = useMemo(() => Object.values(folders).flatMap((folder) =>
    folder.status === "ready" ? folder.entries.filter((entry) => entry.type === "FILE").map((entry) => entry.path) : [])
    .sort(), [folders]);

  /** Every folder listed so far, again (after a discard or an update changed files on disk). */
  const refreshLoaded = useCallback(async () => {
    await Promise.all(Object.keys(folders).map((folder) => load(folder)));
  }, [folders, load]);

  return { folders, expanded, toggle, expand, refresh: load, refreshLoaded, knownFiles };
}
