import { useCallback, useEffect, useRef, useState } from "react";
import { ApiError } from "@/api/client";
import { workspaceApi, type FileContent } from "@/api/workspace";
import { appConfig } from "@/config";

export type SaveState = "idle" | "saving" | "saved" | "failed";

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
  saveState?: SaveState;
};

export type SaveConflict = { path: string; mine: string; theirs: FileContent };

const isUnder = (path: string, folder: string) => path === folder || path.startsWith(folder + "/");

/**
 * Open files (tabs) of one workspace: open, edit, save with the opened version, autosave (debounced, one save in
 * flight per file), rename and delete bookkeeping.
 */
export function useOpenFiles(workspaceId: string | null, { autosave = false, onSaved }: { autosave?: boolean; onSaved?: () => void } = {}) {
  const [files, setFiles] = useState<OpenFile[]>([]);
  const [activePath, setActivePath] = useState<string | null>(null);
  const [conflict, setConflict] = useState<SaveConflict | null>(null);
  // Timers and in-flight saves read the latest files, not the ones of the render that started them.
  const filesRef = useRef<OpenFile[]>([]);
  const timers = useRef(new Map<string, ReturnType<typeof setTimeout>>());
  const inFlight = useRef(new Set<string>());
  const conflictPath = useRef<string | null>(null);
  const latest = useRef({ autosave, onSaved });
  useEffect(() => {
    latest.current = { autosave, onSaved };
  });

  const commit = useCallback((next: (current: OpenFile[]) => OpenFile[]) => {
    filesRef.current = next(filesRef.current);
    setFiles(filesRef.current);
  }, []);

  const update = useCallback((path: string, change: Partial<OpenFile>) => {
    commit((current) => current.map((file) => (file.path === path ? { ...file, ...change } : file)));
  }, [commit]);

  useEffect(() => {
    const pending = timers.current;
    return () => pending.forEach((timer) => clearTimeout(timer));
  }, []);

  /** Opens a file in a tab; quietly: a file that is gone or out of reach is dropped instead of shown failed. */
  const open = useCallback(async (path: string, { quiet = false }: { quiet?: boolean } = {}) => {
    setActivePath(path);
    if (!workspaceId || filesRef.current.some((file) => file.path === path)) return true;
    commit((current) => [...current, { path, status: "loading", content: "", savedContent: "", version: null }]);
    try {
      const read = await workspaceApi.read(workspaceId, path);
      update(path, { status: "ready", content: read.content, savedContent: read.content, version: read.version });
      return true;
    } catch (failure) {
      if (quiet) {
        commit((current) => current.filter((file) => file.path !== path));
        setActivePath((active) => (active === path ? null : active));
      } else {
        update(path, { status: "failed", failure });
      }
      return false;
    }
  }, [workspaceId, commit, update]);

  // The timer calls the latest save (it is defined below).
  const saveRef = useRef<(path: string) => Promise<boolean>>(async () => false);
  const schedule = useCallback((path: string) => {
    clearTimeout(timers.current.get(path));
    timers.current.set(path, setTimeout(() => {
      timers.current.delete(path);
      if (conflictPath.current !== path) void saveRef.current(path);
    }, appConfig.workspace.autosaveDelayMs));
  }, []);

  /** @return true when saved; a 409 opens the conflict (both versions) instead. */
  const save = useCallback(async (path: string, expectedVersion?: string): Promise<boolean> => {
    clearTimeout(timers.current.get(path));
    const file = filesRef.current.find((candidate) => candidate.path === path);
    if (!workspaceId || !file || file.status !== "ready" || inFlight.current.has(path)) return false;
    const sent = file.content;
    inFlight.current.add(path);
    update(path, { saving: true, saveState: "saving", failure: undefined });
    try {
      const saved = await workspaceApi.save(workspaceId, path, sent, expectedVersion ?? file.version);
      update(path, { saving: false, saveState: "saved", savedContent: sent, version: saved.version });
      latest.current.onSaved?.();
      return true;
    } catch (failure) {
      update(path, { saving: false, saveState: "failed" });
      if (failure instanceof ApiError && failure.status === 409) {
        const theirs = await workspaceApi.read(workspaceId, path);
        conflictPath.current = path;
        setConflict({ path, mine: sent, theirs });
        return false;
      }
      update(path, { failure });
      return false;
    } finally {
      inFlight.current.delete(path);
      // Typed on while it was saving: one more save of what is there now.
      const now = filesRef.current.find((candidate) => candidate.path === path);
      if (latest.current.autosave && now && now.status === "ready" && now.content !== now.savedContent
          && now.saveState !== "failed" && conflictPath.current !== path) {
        schedule(path);
      }
    }
  }, [workspaceId, update, schedule]);
  useEffect(() => {
    saveRef.current = save;
  });

  const edit = useCallback((path: string, content: string) => {
    update(path, { content });
    if (latest.current.autosave && conflictPath.current !== path) schedule(path);
  }, [update, schedule]);

  const keepMine = useCallback(async () => {
    if (!conflict) return false;
    setConflict(null);
    conflictPath.current = null;
    return save(conflict.path, conflict.theirs.version);
  }, [conflict, save]);

  const takeTheirs = useCallback(() => {
    if (!conflict) return;
    update(conflict.path, { content: conflict.theirs.content, savedContent: conflict.theirs.content,
      version: conflict.theirs.version, saveState: "saved" });
    setConflict(null);
    conflictPath.current = null;
  }, [conflict, update]);

  const dismissConflict = useCallback(() => {
    setConflict(null);
    conflictPath.current = null;
  }, []);

  const close = useCallback((path: string) => {
    clearTimeout(timers.current.get(path));
    const index = filesRef.current.findIndex((file) => file.path === path);
    commit((current) => current.filter((file) => file.path !== path));
    const next = filesRef.current;
    setActivePath((active) => (active === path ? (next[Math.min(index, next.length - 1)]?.path ?? null) : active));
  }, [commit]);

  /** A file or folder moved: its open files follow it. */
  const renamed = useCallback((from: string, to: string) => {
    const moved = (path: string) => (isUnder(path, from) ? to + path.slice(from.length) : path);
    commit((current) => current.map((file) => ({ ...file, path: moved(file.path) })));
    setActivePath((active) => (active ? moved(active) : active));
  }, [commit]);

  /** A file or folder was deleted: its open files close. */
  const deleted = useCallback((path: string) => {
    commit((current) => current.filter((file) => !isUnder(file.path, path)));
    setActivePath((active) => (active && isUnder(active, path) ? null : active));
  }, [commit]);

  /** After a discard or an update: open files without unsaved edits are read again (closed if they are gone). */
  const reloadUnchanged = useCallback(async () => {
    if (!workspaceId) return;
    for (const file of filesRef.current.filter((candidate) => candidate.status === "ready" && candidate.content === candidate.savedContent)) {
      try {
        const read = await workspaceApi.read(workspaceId, file.path);
        update(file.path, { content: read.content, savedContent: read.content, version: read.version });
      } catch (failure) {
        if (failure instanceof ApiError && failure.status === 404) close(file.path);
      }
    }
  }, [workspaceId, update, close]);

  return { files, activePath, setActivePath, open, reloadUnchanged, edit, save, close, renamed, deleted, conflict, keepMine,
    takeTheirs, dismissConflict };
}
