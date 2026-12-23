import { useCallback, useEffect, useState } from "react";
import { workspaceApi, type ChangedFile } from "@/api/workspace";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { ChangeDiffDialog } from "@/components/workspace/change-diff-dialog";
import { PullRequestDialog } from "@/components/workspace/pull-request-dialog";
import { Button } from "@/components/ui/button";
import { ConfirmDialog } from "@/components/ui/confirm-dialog";
import { Notice } from "@/components/ui/notice";
import { PromptDialog } from "@/components/ui/prompt-dialog";
import { ResourceView } from "@/components/ui/resource-view";
import { Textarea } from "@/components/ui/input";
import { WORKSPACE_COPY as copy } from "@/data/workspace-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

type Dialog = "discard" | "branch" | "pull-request" | null;
/** What an action reports when it worked: a sentence, and a link for a new pull request. */
type Done = { text: string; link?: string };

/**
 * Uncommitted changes and the git actions. The list is read when the panel opens, after actions (refreshKey) and
 * when the window gets focus again — never on a timer, because reading it pauses the workspace for git.
 */
export function ChangesPanel({ workspaceId, canWrite, refreshKey, copyLineLimit, onCopyBlocked, onCount, onFilesChanged, onGitChanged }: {
  workspaceId: string;
  canWrite: boolean;
  refreshKey: number;
  copyLineLimit: number;
  onCopyBlocked: () => void;
  onCount: (count: number) => void;
  /** Files on disk changed (discard): the explorer and open files read them again. */
  onFilesChanged: () => void;
  /** The branch or its commits changed (commit, branch, push): the top bar reads them again. */
  onGitChanged: () => void;
}) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => workspaceApi.changes(workspaceId, signal), [workspaceId]));
  const action = useApiAction(async (work: () => Promise<Done>) => work());
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const [message, setMessage] = useState("");
  const [dialog, setDialog] = useState<Dialog>(null);
  const [comparing, setComparing] = useState<ChangedFile | null>(null);
  const [done, setDone] = useState<Done | null>(null);
  const changes = state.kind === "ready" ? state.data : [];

  useEffect(() => {
    if (refreshKey > 0) reload();
  }, [refreshKey, reload]);
  useEffect(() => {
    window.addEventListener("focus", reload);
    return () => window.removeEventListener("focus", reload);
  }, [reload]);
  useEffect(() => {
    if (state.kind === "ready") onCount(state.data.length);
  }, [state, onCount]);

  async function run(work: () => Promise<Done>, after: "files" | "git") {
    setDone(null);
    const result = await action.run(work);
    if (!result.ok) return false;
    setDialog(null);
    setSelected(new Set());
    setDone(result.value);
    reload();
    if (after === "files") onFilesChanged();
    onGitChanged();
    return true;
  }

  const selectedPaths = changes.filter((change) => selected.has(change.path)).map((change) => change.path);

  return (
    <div className="flex h-full flex-col text-sm">
      <div className="flex items-center gap-1 border-b border-line px-3 py-1.5">
        <Button size="sm" variant="ghost" onClick={reload}>{copy.changes.refresh}</Button>
        {canWrite && changes.length > 0 && (
          <label className="ml-auto flex items-center gap-1.5 text-xs text-muted">
            <input type="checkbox" checked={selectedPaths.length === changes.length}
                   onChange={(event) => setSelected(event.target.checked ? new Set(changes.map((change) => change.path)) : new Set())} />
            {copy.changes.selectAll}
          </label>
        )}
      </div>
      <div className="min-h-0 flex-1 overflow-y-auto">
        <ResourceView state={state} loadingLabel={copy.changes.loading} retryLabel={copy.retry} onRetry={reload}>
          {(list) => list.length === 0 ? <p className="p-3 text-xs text-muted">{copy.changes.none}</p> : (
            <ul className="py-1">
              {list.map((change) => (
                <li key={change.path} className="flex items-center gap-2 px-3 py-1 hover:bg-selected">
                  {canWrite && (
                    <input type="checkbox" aria-label={copy.changes.select(change.path)} checked={selected.has(change.path)}
                           onChange={(event) => setSelected((current) => {
                             const next = new Set(current);
                             if (event.target.checked) next.add(change.path);
                             else next.delete(change.path);
                             return next;
                           })} />
                  )}
                  <button type="button" aria-label={copy.changes.open(change.path)} className="min-w-0 flex-1 truncate text-left font-mono text-xs"
                          onClick={() => setComparing(change)} title={copy.changes.typeNames[change.changeType]}>
                    {change.path}
                  </button>
                  <span className="w-4 text-center font-mono text-xs font-bold text-action" title={copy.changes.typeNames[change.changeType]}>
                    {copy.changes.types[change.changeType] ?? "?"}
                  </span>
                </li>
              ))}
            </ul>
          )}
        </ResourceView>
      </div>

      {canWrite && (
        <div className="space-y-2 border-t border-line p-3">
          {done && (
            <Notice tone="ok">
              {done.text}
              {done.link && <> <a href={done.link} target="_blank" rel="noopener noreferrer" className="underline">{copy.changes.prLink}</a></>}
            </Notice>
          )}
          {!dialog && <ApiErrorNotice error={action.error} />}
          <label className="sr-only" htmlFor="commitMessage">{copy.changes.message}</label>
          <Textarea id="commitMessage" rows={2} placeholder={copy.changes.message} value={message} onChange={(e) => setMessage(e.target.value)} />
          <div className="flex flex-wrap gap-2">
            <Button size="sm" disabled={action.pending || !message.trim() || changes.length === 0}
                    onClick={async () => {
                      if (await run(async () => {
                        const commit = await workspaceApi.commit(workspaceId, message.trim(), selectedPaths.length ? selectedPaths : null);
                        return { text: copy.changes.committed(commit.commitSha, commit.branchName) };
                      }, "git")) setMessage("");
                    }}>
              {action.pending ? copy.changes.committing : copy.changes.commit(selectedPaths.length || null)}
            </Button>
            <Button size="sm" variant="outline" disabled={action.pending || selectedPaths.length === 0} onClick={() => setDialog("discard")}>
              {copy.changes.discard}
            </Button>
          </div>
          <div className="flex flex-wrap gap-2">
            <Button size="sm" variant="ghost" onClick={() => setDialog("branch")}>{copy.changes.branch}</Button>
            <Button size="sm" variant="ghost" disabled={action.pending}
                    onClick={() => run(async () => ({ text: copy.changes.pushed((await workspaceApi.push(workspaceId)).branchName) }), "git")}>
              {copy.changes.push}
            </Button>
            <Button size="sm" variant="ghost" onClick={() => setDialog("pull-request")}>{copy.changes.pullRequest}</Button>
          </div>
        </div>
      )}

      <ChangeDiffDialog workspaceId={workspaceId} change={comparing} copy={{ ...copy.diff, retry: copy.retry }}
                        copyLineLimit={copyLineLimit} onCopyBlocked={onCopyBlocked} onClose={() => setComparing(null)} />
      <ConfirmDialog open={dialog === "discard"} title={copy.changes.discardTitle(selectedPaths.length)} body={copy.changes.discardBody}
                     confirmLabel={copy.changes.discard} cancelLabel={copy.cancel} pending={action.pending} error={action.error}
                     onCancel={() => setDialog(null)}
                     onConfirm={() => run(async () => ({
                       text: copy.changes.discarded((await workspaceApi.discard(workspaceId, selectedPaths)).discardedFileCount) }), "files")} />
      {dialog === "branch" && (
        <PromptDialog open title={copy.changes.branchTitle} label={copy.changes.branchLabel} confirmLabel={copy.changes.branchCreate}
                      cancelLabel={copy.cancel} pending={action.pending} error={action.error} onCancel={() => setDialog(null)}
                      onConfirm={(name) => run(async () => ({ text: copy.changes.branched((await workspaceApi.createBranch(workspaceId, name)).branchName) }), "git")} />
      )}
      {dialog === "pull-request" && (
        <PullRequestDialog open copy={copy.changes} cancelLabel={copy.cancel} pending={action.pending} error={action.error}
                           onCancel={() => setDialog(null)}
                           onCreate={(title, body) => run(async () => {
                             const opened = await workspaceApi.openPullRequest(workspaceId, title, body);
                             return { text: copy.changes.prOpened(opened.pullRequestNumber), link: opened.pullRequestUrl };
                           }, "git")} />
      )}
    </div>
  );
}
