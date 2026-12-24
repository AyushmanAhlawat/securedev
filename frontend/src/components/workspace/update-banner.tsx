import { useState } from "react";
import { Link } from "react-router-dom";
import { ApiError } from "@/api/client";
import { workspaceApi } from "@/api/workspace";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { appConfig } from "@/config";
import { WORKSPACE_COPY as copy } from "@/data/workspace-copy";
import { useApiAction } from "@/lib/use-api-action";

/**
 * Shown while the workspace is behind its default branch (K): update now; "commit first" and conflicts come back as
 * the server's answer (a conflict changes nothing and lists the files).
 */
export function UpdateBanner({ workspaceId, defaultBranch, commitsBehind, githubLinked, onUpdated }: {
  workspaceId: string;
  /** An update may create a merge commit, which carries the member's GitHub identity (BS-B2). */
  githubLinked: boolean;
  defaultBranch: string;
  commitsBehind: number;
  onUpdated: () => void;
}) {
  const update = useApiAction(workspaceApi.updateFromDefaultBranch);
  const [conflictClosed, setConflictClosed] = useState(false);

  async function run() {
    setConflictClosed(false);
    const result = await update.run(workspaceId);
    if (result.ok) onUpdated();
  }

  const conflict = update.error instanceof ApiError && update.error.conflictingPaths.length > 0 ? update.error : null;

  return (
    <div className="flex flex-wrap items-center gap-3 border-b border-line bg-action/10 px-4 py-1.5 text-sm" role="status">
      <span>{copy.update.behind(defaultBranch, commitsBehind)}</span>
      {githubLinked ? (
        <Button size="sm" disabled={update.pending} onClick={run}>{update.pending ? copy.update.updating : copy.update.updateNow}</Button>
      ) : (
        <span>{copy.update.linkGithub} <Link to={appConfig.routes.settingsProfile} className="underline">{copy.changes.linkGithubAction}</Link></span>
      )}
      {update.error !== null && !conflict && <ApiErrorNotice error={update.error} />}
      <Dialog open={conflict !== null && !conflictClosed} title={copy.update.conflictTitle} onClose={() => setConflictClosed(true)}
              closeLabel={copy.update.close}>
        <p className="text-sm text-muted">{copy.update.conflictBody}</p>
        <ul className="mt-3 space-y-1 font-mono text-xs">{(conflict?.conflictingPaths ?? []).map((path) => <li key={path}>{path}</li>)}</ul>
      </Dialog>
    </div>
  );
}
