import { useCallback, useEffect, useRef } from "react";
import { workspaceApi, type SetupLog } from "@/api/workspace";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { appConfig } from "@/config";
import { guardCopies } from "@/lib/copy-guard";
import { startPolling } from "@/lib/github-popup";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

type Copy = {
  loading: string;
  none: string;
  retry: string;
  states: Record<string, string>;
  attempt: (number: number) => string;
  version: (number: number) => string;
  duration: (seconds: number) => string;
  failedCommand: (number: number, count: number) => string;
  truncated: string;
  runAgain: string;
  starting: string;
  empty: string;
};

/** The workspace's setup: its state and log (asked again while it runs), and "Run setup again" for writers. */
export function SetupLogView({ workspaceId, canRun, copyLineLimit, onCopyBlocked, copy }: {
  workspaceId: string;
  canRun: boolean;
  copyLineLimit: number;
  onCopyBlocked: () => void;
  copy: Copy;
}) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => workspaceApi.setupLog(workspaceId, signal), [workspaceId]));
  const rerun = useApiAction(workspaceApi.runSetupAgain);
  const running = state.kind === "ready" && state.data.state === "RUNNING";

  useEffect(() => {
    if (!running) return;
    return startPolling(async () => {
      reload();
      return true;
    }, { intervalMs: appConfig.workspace.setupPollIntervalMs });
  }, [running, reload]);

  return (
    <div className="space-y-3 p-3">
      {canRun && (
        <Button size="sm" disabled={rerun.pending || running} onClick={async () => { if ((await rerun.run(workspaceId)).ok) reload(); }}>
          {rerun.pending ? copy.starting : copy.runAgain}
        </Button>
      )}
      <ApiErrorNotice error={rerun.error} />
      <ResourceView state={state} loadingLabel={copy.loading} retryLabel={copy.retry} onRetry={reload}>
        {(setup) => setup.state === "NONE" ? <p className="text-sm text-muted">{copy.none}</p> : (
          <SetupDetails setup={setup} copy={copy} copyLineLimit={copyLineLimit} onCopyBlocked={onCopyBlocked} />
        )}
      </ResourceView>
    </div>
  );
}

function SetupDetails({ setup, copy, copyLineLimit, onCopyBlocked }: { setup: SetupLog; copy: Copy; copyLineLimit: number; onCopyBlocked: () => void }) {
  const box = useRef<HTMLPreElement>(null);
  const latest = useRef({ copyLineLimit, onCopyBlocked });
  useEffect(() => {
    latest.current = { copyLineLimit, onCopyBlocked };
  });
  useEffect(() => guardCopies(box.current!, () => window.getSelection()?.toString() ?? "", () => latest.current.copyLineLimit,
    () => latest.current.onCopyBlocked()), []);
  const failed = setup.state === "FAILED" || setup.state === "TIMED_OUT";
  return (
    <div className="space-y-2">
      <div className="flex flex-wrap items-center gap-2 text-xs text-muted">
        <Badge variant={setup.state === "SUCCEEDED" ? "soft" : failed ? "bad" : "outline"}>{copy.states[setup.state] ?? setup.state}</Badge>
        {setup.attemptNumber !== undefined && <span>{copy.attempt(setup.attemptNumber)}</span>}
        {setup.definitionVersion !== undefined && <span>{copy.version(setup.definitionVersion)}</span>}
        {setup.durationSeconds !== undefined && <span>{copy.duration(setup.durationSeconds)}</span>}
        {setup.failedCommandNumber !== undefined && setup.commandCount !== undefined && (
          <span className="text-bad">{copy.failedCommand(setup.failedCommandNumber, setup.commandCount)}</span>)}
      </div>
      {setup.logTruncated && <Notice tone="warn">{copy.truncated}</Notice>}
      <pre ref={box} className="max-h-72 overflow-auto rounded-lg border border-line bg-black p-3 font-mono text-xs text-white">
        {setup.log || copy.empty}
      </pre>
    </div>
  );
}
