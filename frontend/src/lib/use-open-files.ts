import { useCallback, useState } from "react";
import { ApiError } from "@/api/client";
import { workspaceApi, type FileContent } from "@/api/workspace";

export type OpenFile = {
  path: string;
  status: "loading" | "ready" | "failed";
  /** In memory only: never written to browser storage. */
  content: string;
  savedContent: string;
  /** The version the editor opened or last saved (the server's ETag value). */
  version: string | null;
  failure?: unknown;
  saving?: boolean;
};

export type SaveConflict = { path: string; mine: string; theirs: FileContent };

const isUnder = (path: string, folder: string) => path === folder || path.startsWith(folder + "/");

/** Open files (tabs) of one workspace: open, edit, save with the opened version, rename and delete bookkeeping. */
export function useOpenFiles(workspaceId: string | null) {
  const [files, setFiles] = useState<OpenFile[]>([]);
  const [activePath, setActivePath] = useState<string | null>(null);
  const [conflict, setConflict] = useState<SaveConflict | null>(null);

  const update = useCallback((path: string, change: Partial<OpenFile>) => {
    setFiles((current) => current.map((file) => (file.path === path ? { ...file, ...change } : file)));
  }, []);

  const open = useCallback(async (path: string) => {
    setActivePath(path);
    if (!workspaceId || files.some((file) => file.path === path)) return;
    setFiles((current) => [...current, { path, status: "loading", content: "", savedContent: "", version: null }]);
    try {
      const read = await workspaceApi.read(workspaceId, path);
      update(path, { status: "ready", content: read.content, savedContent: read.content, version: read.version });
    } catch (failure) {
      update(path, { status: "failed", failure });
    }
  }, [workspaceId, files, update]);

  const edit = useCallback((path: string, content: string) => update(path, { content }), [update]);

  /** @return true when saved; a 409 opens the conflict (both versions) instead. */
  const save = useCallback(async (path: string, expectedVersion?: string) => {
    const file = files.find((candidate) => candidate.path === path);
    if (!workspaceId || !file || file.status !== "ready") return false;
    update(path, { saving: true, failure: undefined });
    try {
      const saved = await workspaceApi.save(workspaceId, path, file.content, expectedVersion ?? file.version);
      update(path, { saving: false, savedContent: file.content, version: saved.version });
      return true;
    } catch (failure) {
      update(path, { saving: false });
      if (failure instanceof ApiError && failure.status === 409) {
        const theirs = await workspaceApi.read(workspaceId, path);
        setConflict({ path, mine: file.content, theirs });
        return false;
      }
      update(path, { failure });
      return false;
    }
  }, [workspaceId, files, update]);

  const keepMine = useCallback(async () => {
    if (!conflict) return;
    setConflict(null);
    await save(conflict.path, conflict.theirs.version);
  }, [conflict, save]);

  const takeTheirs = useCallback(() => {
    if (!conflict) return;
    update(conflict.path, { content: conflict.theirs.content, savedContent: conflict.theirs.content, version: conflict.theirs.version });
    setConflict(null);
  }, [conflict, update]);

  const close = useCallback((path: string) => {
    setFiles((current) => {
      const index = current.findIndex((file) => file.path === path);
      const next = current.filter((file) => file.path !== path);
      setActivePath((active) => (active === path ? (next[Math.min(index, next.length - 1)]?.path ?? null) : active));
      return next;
    });
  }, []);

  /** A file or folder moved: its open files follow it. */
  const renamed = useCallback((from: string, to: string) => {
    const moved = (path: string) => (isUnder(path, from) ? to + path.slice(from.length) : path);
    setFiles((current) => current.map((file) => ({ ...file, path: moved(file.path) })));
    setActivePath((active) => (active ? moved(active) : active));
  }, []);

  /** A file or folder was deleted: its open files close. */
  const deleted = useCallback((path: string) => {
    setFiles((current) => current.filter((file) => !isUnder(file.path, path)));
    setActivePath((active) => (active && isUnder(active, path) ? null : active));
  }, []);

  /** After a discard or an update: open files without unsaved edits are read again (closed if they are gone). */
  const reloadUnchanged = useCallback(async () => {
    if (!workspaceId) return;
    for (const file of files.filter((candidate) => candidate.status === "ready" && candidate.content === candidate.savedContent)) {
      try {
        const read = await workspaceApi.read(workspaceId, file.path);
        update(file.path, { content: read.content, savedContent: read.content, version: read.version });
      } catch (failure) {
        if (failure instanceof ApiError && failure.status === 404) close(file.path);
      }
    }
  }, [workspaceId, files, update, close]);

  return { files, activePath, setActivePath, open, reloadUnchanged, edit, save, close, renamed, deleted, conflict, keepMine, takeTheirs,
    dismissConflict: () => setConflict(null) };
}
