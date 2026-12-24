import { useCallback, useEffect, useState } from "react";
import { workspaceApi, type TestRun } from "@/api/workspace";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { GuardedLog } from "@/components/workspace/guarded-log";
import { appConfig } from "@/config";
import { WORKSPACE_COPY } from "@/data/workspace-copy";
import { startPolling } from "@/lib/github-popup";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

type Copy = typeof WORKSPACE_COPY.tests & { retry: string };

/**
 * Feature T: the workspace's test runs — what the gate says about the current commit, "Run tests" (writers), the
 * latest runs per commit and one run's log (followed while it runs; copies follow the project's copy limit).
 */
export function TestsPanel({ workspaceId, canRun, copyLineLimit, onCopyBlocked, copy }: {
  workspaceId: string;
  canRun: boolean;
  copyLineLimit: number;
  onCopyBlocked: () => void;
  copy: Copy;
}) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => workspaceApi.testRuns(workspaceId, signal), [workspaceId]));
  const start = useApiAction(workspaceApi.startTestRun);
  const [chosen, setChosen] = useState<number | null>(null);
  const runs = state.kind === "ready" ? state.data.runs : [];
  const shownRunId = chosen ?? runs[0]?.runId ?? null;
  const running = runs.some((run) => run.status === "RUNNING");

  useEffect(() => {
    if (!running) return;
    return startPolling(async () => {
      reload();
      return true;
    }, { intervalMs: appConfig.workspace.testPollIntervalMs });
  }, [running, reload]);

  return (
    <div className="space-y-3 p-3 text-sm">
      <ResourceView state={state} loadingLabel={copy.loading} retryLabel={copy.retry} onRetry={reload}>
        {(data) => !data.testsDefined ? <Notice>{copy.noTests}</Notice> : (
          <>
            <div className="flex flex-wrap items-center gap-2">
              {canRun && (
                <Button size="sm" disabled={start.pending || running}
                        onClick={async () => { if ((await start.run(workspaceId)).ok) { setChosen(null); reload(); } }}>
                  {start.pending ? copy.starting : copy.run}
                </Button>
              )}
              <Badge variant="outline">{copy.modes[data.gate.mode] ?? data.gate.mode}</Badge>
              <span className="text-xs text-muted">{copy.current(data.gate.headSha, copy.verdicts[data.gate.verdict] ?? data.gate.verdict)}</span>
            </div>
            <ApiErrorNotice error={start.error} />
            {runs.length === 0 ? <p className="text-xs text-muted">{copy.none}</p> : (
              <div className="flex gap-3">
                <ul aria-label={copy.runs} className="w-56 shrink-0 space-y-1">
                  {runs.map((run) => (
                    <li key={run.runId}>
                      <button type="button" aria-label={copy.open(run.commitSha, copy.states[run.status] ?? run.status)}
                              aria-pressed={run.runId === shownRunId}
                              className={run.runId === shownRunId ? "w-full rounded bg-selected px-2 py-1 text-left" : "w-full rounded px-2 py-1 text-left hover:bg-selected"}
                              onClick={() => setChosen(run.runId)}>
                        <RunSummary run={run} copy={copy} />
                      </button>
                    </li>
                  ))}
                </ul>
                {shownRunId !== null && (
                  <div className="min-w-0 flex-1">
                    <RunLog key={shownRunId} workspaceId={workspaceId} runId={shownRunId} copy={copy}
                            copyLineLimit={copyLineLimit} onCopyBlocked={onCopyBlocked} />
                  </div>
                )}
              </div>
            )}
          </>
        )}
      </ResourceView>
    </div>
  );
}

function RunSummary({ run, copy }: { run: TestRun; copy: Copy }) {
  const failed = run.status === "FAILED" || run.status === "TIMED_OUT";
  const why = run.missingTool ? copy.missingTool(run.missingTool)
    : run.failureReason ? copy.reasons[run.failureReason] ?? run.failureReason
    : run.failedCommandNumber !== null && failed ? copy.failedCommand(run.failedCommandNumber, run.commandCount) : null;
  return (
    <span className="flex flex-wrap items-center gap-1.5 text-xs">
      <span className="font-mono">{copy.commit(run.commitSha)}</span>
      <Badge variant={run.status === "PASSED" ? "soft" : failed ? "bad" : "outline"}>{copy.states[run.status] ?? run.status}</Badge>
      <span className="text-muted">{copy.duration(run.durationSeconds)}</span>
      {!run.cleanWorkTree && <span className="text-muted">{copy.dirty}</span>}
      {why && <span className="w-full text-bad">{why}</span>}
    </span>
  );
}

/** One run's log, read again while the run is going on. */
function RunLog({ workspaceId, runId, copy, copyLineLimit, onCopyBlocked }: {
  workspaceId: string; runId: number; copy: Copy; copyLineLimit: number; onCopyBlocked: () => void;
}) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => workspaceApi.testRun(workspaceId, runId, signal),
    [workspaceId, runId]));
  const running = state.kind === "ready" && state.data.status === "RUNNING";
  useEffect(() => {
    if (!running) return;
    return startPolling(async () => {
      reload();
      return true;
    }, { intervalMs: appConfig.workspace.testPollIntervalMs });
  }, [running, reload]);
  return (
    <ResourceView state={state} loadingLabel={copy.loading} retryLabel={copy.retry} onRetry={reload}>
      {(run) => (
        <div className="space-y-2">
          {run.logTruncated && <Notice tone="warn">{copy.truncated}</Notice>}
          <GuardedLog text={run.log} emptyLabel={copy.empty} copyLineLimit={copyLineLimit} onCopyBlocked={onCopyBlocked}
                      label={copy.open(run.commitSha, copy.states[run.status] ?? run.status)} />
        </div>
      )}
    </ResourceView>
  );
}
