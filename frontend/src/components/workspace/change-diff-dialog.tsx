import { lazy, Suspense, useCallback, useEffect, useRef } from "react";
import { ApiError } from "@/api/client";
import { workspaceApi, type ChangedFile } from "@/api/workspace";
import { Dialog } from "@/components/ui/dialog";
import { LoadingState } from "@/components/ui/loading-state";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { guardCopies } from "@/lib/copy-guard";
import { originalFromDiff } from "@/lib/unified-diff";
import { useApiResource } from "@/lib/use-api-resource";

const CodeDiff = lazy(() => import("@/components/workspace/code-diff"));

type Copy = { title: (path: string) => string; loading: string; close: string; asText: string; truncated: string; retry: string };

type Comparison = { kind: "side-by-side"; original: string; modified: string } | { kind: "text"; diffText: string; truncated: boolean };

/** One changed file: the last commit and now, side by side (read-only, with the copy limit). */
export function ChangeDiffDialog({ workspaceId, change, copy, copyLineLimit, onCopyBlocked, onClose }: {
  workspaceId: string;
  change: ChangedFile | null;
  copy: Copy;
  copyLineLimit: number;
  onCopyBlocked: () => void;
  onClose: () => void;
}) {
  return (
    <Dialog open={change !== null} wide title={change ? copy.title(change.path) : ""} onClose={onClose} closeLabel={copy.close}>
      {change && <ComparisonView workspaceId={workspaceId} change={change} copy={copy} copyLineLimit={copyLineLimit} onCopyBlocked={onCopyBlocked} />}
    </Dialog>
  );
}

function ComparisonView({ workspaceId, change, copy, copyLineLimit, onCopyBlocked }: {
  workspaceId: string; change: ChangedFile; copy: Copy; copyLineLimit: number; onCopyBlocked: () => void;
}) {
  const { state, reload } = useApiResource(useCallback(async (signal: AbortSignal): Promise<Comparison> => {
    const deleted = change.changeType === "DELETED";
    const [diff, current] = await Promise.all([
      change.changeType === "UNTRACKED" ? Promise.resolve({ diffText: "", truncated: false }) : workspaceApi.diff(workspaceId, change.path, signal),
      deleted ? Promise.resolve("") : workspaceApi.read(workspaceId, change.path, signal).then((file) => file.content).catch((failure: unknown) => {
        if (failure instanceof ApiError && failure.status === 413) return null;
        throw failure;
      }),
    ]);
    if (current === null || diff.truncated) return { kind: "text", diffText: diff.diffText, truncated: diff.truncated };
    if (change.changeType === "UNTRACKED") return { kind: "side-by-side", original: "", modified: current };
    const original = originalFromDiff(current, diff.diffText);
    return original === null ? { kind: "text", diffText: diff.diffText, truncated: false } : { kind: "side-by-side", original, modified: current };
  }, [workspaceId, change]));

  return (
    <ResourceView state={state} loadingLabel={copy.loading} retryLabel={copy.retry} onRetry={reload}>
      {(comparison) => comparison.kind === "side-by-side" ? (
        <div className="h-[60vh] overflow-hidden rounded-lg border border-line">
          <Suspense fallback={<LoadingState label={copy.loading} />}>
            <CodeDiff path={change.path} original={comparison.original} modified={comparison.modified}
                      copyLineLimit={copyLineLimit} onCopyBlocked={onCopyBlocked} />
          </Suspense>
        </div>
      ) : <DiffText comparison={comparison} copy={copy} copyLineLimit={copyLineLimit} onCopyBlocked={onCopyBlocked} />}
    </ResourceView>
  );
}

function DiffText({ comparison, copy, copyLineLimit, onCopyBlocked }: {
  comparison: { diffText: string; truncated: boolean }; copy: Copy; copyLineLimit: number; onCopyBlocked: () => void;
}) {
  const box = useRef<HTMLPreElement>(null);
  const latest = useRef({ copyLineLimit, onCopyBlocked });
  useEffect(() => {
    latest.current = { copyLineLimit, onCopyBlocked };
  });
  useEffect(() => guardCopies(box.current!, () => window.getSelection()?.toString() ?? "", () => latest.current.copyLineLimit,
    () => latest.current.onCopyBlocked()), []);
  return (
    <div className="space-y-2">
      <Notice tone="warn">{comparison.truncated ? copy.truncated : copy.asText}</Notice>
      <pre ref={box} className="max-h-[55vh] overflow-auto rounded-lg border border-line bg-black p-3 font-mono text-xs text-white">{comparison.diffText}</pre>
    </div>
  );
}
