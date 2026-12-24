import { useCallback, useEffect, useState } from "react";
import { Link } from "react-router-dom";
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
import { appConfig } from "@/config";
import { WORKSPACE_COPY as copy } from "@/data/workspace-copy";
import { runTestsAndWait } from "@/lib/test-run";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

type Dialog = "discard" | "branch" | "pull-request" | "bypass" | null;
/** What an action reports: a sentence, a link for a new pull request; "bad" when it did not get through (tests). */
type Done = { text: string; link?: string; tone?: "ok" | "bad" };

/**
 * Uncommitted changes and the git actions. The list is read when the panel opens, after actions (refreshKey) and
 * when the window gets focus again — never on a timer, because reading it pauses the workspace for git.
 */
export function ChangesPanel({ workspaceId, canWrite, githubLinked, refreshKey, copyLineLimit, onCopyBlocked, onCount, onFilesChanged, onGitChanged }: {
  workspaceId: string;
  canWrite: boolean;
  /** Branch, commit, push and pull request carry the member's GitHub identity: without one they are off (BS-B2). */
  githubLinked: boolean;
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
  // Feature T: what the test gate says about the current commit (read with the changes).
  const tests = useApiResource(useCallback((signal: AbortSignal) => workspaceApi.testRuns(workspaceId, signal), [workspaceId]));
  const reloadTests = tests.reload;
  const gate = tests.state.kind === "ready" ? tests.state.data.gate : null;
  const testsDefined = tests.state.kind === "ready" && tests.state.data.testsDefined;
  const blocked = gate?.blocked ?? false;
  const action = useApiAction(async (work: () => Promise<Done>) => work());
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const [message, setMessage] = useState("");
  const [dialog, setDialog] = useState<Dialog>(null);
  const [comparing, setComparing] = useState<ChangedFile | null>(null);
  const [done, setDone] = useState<Done | null>(null);
  const changes = state.kind === "ready" ? state.data : [];

  useEffect(() => {
    if (refreshKey > 0) {
      reload();
      reloadTests();
    }
  }, [refreshKey, reload, reloadTests]);
  useEffect(() => {
    window.addEventListener("focus", reload);
    window.addEventListener("focus", reloadTests);
    return () => {
      window.removeEventListener("focus", reload);
      window.removeEventListener("focus", reloadTests);
    };
  }, [reload, reloadTests]);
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
    reloadTests();
    if (after === "files") onFilesChanged();
    onGitChanged();
    return true;
  }

  const selectedPaths = changes.filter((change) => selected.has(change.path)).map((change) => change.path);

  /** Feature T: run the tests on the current commit; push only if they pass. */
  async function testAndPush() {
    if (!githubLinked || !testsDefined || action.pending) return;
    await run(async () => {
      const tested = await runTestsAndWait(workspaceId);
      if (tested.status !== "PASSED") return { text: copy.changes.testsFailed, tone: "bad" as const };
      return { text: copy.changes.testsPassedPushed((await workspaceApi.push(workspaceId)).branchName) };
    }, "git");
  }

  return (
    <div className="flex h-full flex-col text-sm" onKeyDown={(event) => {
      if (event.key === "Enter" && (event.metaKey || event.ctrlKey) && canWrite) {
        event.preventDefault();
        void testAndPush();
      }
    }}>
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
            <Notice tone={done.tone ?? "ok"}>
              {done.text}
              {done.link && <> <a href={done.link} target="_blank" rel="noopener noreferrer" className="underline">{copy.changes.prLink}</a></>}
            </Notice>
          )}
          {!githubLinked && (
            <Notice>
              {copy.changes.linkGithub} <Link to={appConfig.routes.settingsProfile} className="underline">{copy.changes.linkGithubAction}</Link>
            </Notice>
          )}
          {githubLinked && gate?.blocked && gate.message && <Notice tone="warn">{gate.message}</Notice>}
          {githubLinked && gate?.warned && <Notice tone="warn">{copy.changes.gateWarning}</Notice>}
          {!dialog && <ApiErrorNotice error={action.error} />}
          <label className="sr-only" htmlFor="commitMessage">{copy.changes.message}</label>
          <Textarea id="commitMessage" rows={2} placeholder={copy.changes.message} value={message} onChange={(e) => setMessage(e.target.value)} />
          <div className="flex flex-wrap gap-2">
            <Button size="sm" disabled={action.pending || !githubLinked || !message.trim() || changes.length === 0}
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
            <Button size="sm" variant="ghost" disabled={!githubLinked} onClick={() => setDialog("branch")}>{copy.changes.branch}</Button>
            <Button size="sm" variant="ghost" disabled={action.pending || !githubLinked || blocked}
                    onClick={() => run(async () => ({ text: copy.changes.pushed((await workspaceApi.push(workspaceId)).branchName) }), "git")}>
              {copy.changes.push}
            </Button>
            <Button size="sm" variant="ghost" disabled={!githubLinked || (blocked && !gate?.canBypass)}
                    onClick={() => setDialog("pull-request")}>{copy.changes.pullRequest}</Button>
          </div>
          {testsDefined && (
            <div className="flex flex-wrap items-center gap-2">
              <Button size="sm" disabled={action.pending || !githubLinked} title={copy.changes.testAndPushShortcut} onClick={testAndPush}>
                {action.pending ? copy.changes.testing : copy.changes.testAndPush}
              </Button>
              {blocked && gate?.canBypass && (
                <Button size="sm" variant="ghost" disabled={action.pending || !githubLinked} onClick={() => setDialog("bypass")}>
                  {copy.changes.pushWithoutTests}
                </Button>
              )}
            </div>
          )}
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
      {dialog === "bypass" && (
        <PromptDialog open title={copy.changes.bypassTitle} label={copy.changes.bypassLabel} confirmLabel={copy.changes.bypassConfirm}
                      cancelLabel={copy.cancel} pending={action.pending} error={action.error} onCancel={() => setDialog(null)}
                      onConfirm={(reason) => run(async () => ({ text: copy.changes.pushed((await workspaceApi.push(workspaceId, reason)).branchName) }), "git")} />
      )}
      {dialog === "pull-request" && (
        <PullRequestDialog open copy={copy.changes} cancelLabel={copy.cancel} pending={action.pending} error={action.error}
                           bypassLabel={blocked && gate?.canBypass ? copy.changes.prBypassLabel : undefined}
                           onCancel={() => setDialog(null)}
                           onCreate={(title, body, bypassReason) => run(async () => {
                             const opened = await workspaceApi.openPullRequest(workspaceId, title, body, bypassReason);
                             return { text: copy.changes.prOpened(opened.pullRequestNumber), link: opened.pullRequestUrl };
                           }, "git")} />
      )}
    </div>
  );
}
