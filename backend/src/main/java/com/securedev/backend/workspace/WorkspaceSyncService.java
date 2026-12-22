package com.securedev.backend.workspace;

import com.securedev.backend.workspace.dto.WorkspaceSyncStatusResponse;
import com.securedev.backend.workspace.dto.WorkspaceUpdateResponse;

/** Keeps a workspace in step with the project's default branch. */
public interface WorkspaceSyncService {

    /**
     * Same checks as the file and change routes (own workspace, still a member, project ACTIVE, workspace READY).
     * Under the workspace's git lock: fetches the default branch from the local mirror (no network), then counts.
     *
     * @throws org.springframework.web.server.ResponseStatusException 404 / 409 as for other workspace routes,
     *         409 if the repository mirror is missing or git fails (safe message)
     */
    WorkspaceSyncStatusResponse getWorkspaceSyncStatus(Long actingUserAccountId, String workspaceId);

    /**
     * Brings the default branch into the current branch: fast-forward when possible, else a merge commit (the
     * caller is the author). Under the SAME per-workspace lock as commit and push. Never discards anything.
     * Afterwards a folder member's folder + build files are re-applied (new build files appear).
     *
     * @throws org.springframework.web.server.ResponseStatusException 409 "Commit your changes first" for any
     *         uncommitted change, 409 "Build files were changed — discard them to update" when ONLY read-only
     *         build files changed, 409 if git fails (safe message)
     * @throws WorkspaceUpdateConflictException on conflicts: merge aborted, workspace exactly as before
     */
    WorkspaceUpdateResponse updateFromDefaultBranch(Long actingUserAccountId, String workspaceId);
}
