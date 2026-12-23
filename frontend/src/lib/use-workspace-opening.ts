import { useCallback, useEffect, useState } from "react";
import { projectPageApi, type ProjectOverview } from "@/api/project-page";
import { workspaceApi, type WorkspaceState } from "@/api/workspace";
import { appConfig } from "@/config";
import { startPolling } from "@/lib/github-popup";

export type WorkspaceOpening =
  | { kind: "loading" }
  | { kind: "failed"; failure: unknown }
  | { kind: "not-member"; overview: ProjectOverview }
  | { kind: "inactive"; overview: ProjectOverview }
  | { kind: "preparing"; overview: ProjectOverview }
  | { kind: "prepare-failed"; overview: ProjectOverview }
  | { kind: "ready"; overview: ProjectOverview; workspace: WorkspaceState };

/**
 * The project's access summary first (member, read-only, permissions), then my workspace: opened (or created) and,
 * while it is being prepared, asked about again every few seconds.
 */
export function useWorkspaceOpening(projectId: number) {
  const [opening, setOpening] = useState<WorkspaceOpening>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let current = true;
    let stopPolling: (() => void) | undefined;
    (async () => {
      try {
        const overview = await projectPageApi.overview(projectId);
        if (!current) return;
        if (!overview.project.member) return setOpening({ kind: "not-member", overview });
        if (overview.project.status !== "ACTIVE") return setOpening({ kind: "inactive", overview });
        const opened = await workspaceApi.open(projectId);
        if (!current) return;
        const settle = (workspace: WorkspaceState) => {
          if (workspace.status === "READY") setOpening({ kind: "ready", overview, workspace });
          else if (workspace.status === "FAILED") setOpening({ kind: "prepare-failed", overview });
          else setOpening({ kind: "preparing", overview });
          return workspace.status !== "READY" && workspace.status !== "FAILED";
        };
        if (settle(opened)) {
          stopPolling = startPolling(async () => (current ? settle(await workspaceApi.get(opened.workspaceId)) : false),
            { intervalMs: appConfig.workspace.preparePollIntervalMs });
        }
      } catch (failure) {
        if (current) setOpening({ kind: "failed", failure });
      }
    })();
    return () => {
      current = false;
      stopPolling?.();
    };
  }, [projectId, attempt]);

  const retry = useCallback(() => {
    setOpening({ kind: "loading" });
    setAttempt((value) => value + 1);
  }, []);

  return { opening, retry };
}
