package com.securedev.backend.workspace;

/**
 * Deletes a workspace completely: its row, its work tree folder and its git store.
 * Branches already pushed to GitHub and workspace_branches rows are kept (audit trail).
 */
public interface WorkspaceDeletionService {

    /**
     * Deletes the row in the caller's transaction (if any); WORKSPACE_DELETED is recorded and the folders are
     * deleted only after that transaction commits. Unknown ids do nothing.
     *
     * @param actingUserAccountId who caused the deletion (e.g. the owner removing a member)
     * @throws IllegalStateException if a folder would resolve outside the workspace or git store root
     *                               (nothing is deleted then)
     */
    void deleteWorkspace(String workspaceId, Long actingUserAccountId);

    /**
     * Deletes the member's workspace in this project (one per user per project), e.g. when the owner removes
     * the member. A workspace whose folders resolve outside the roots is skipped and logged, never thrown,
     * so the member removal itself still goes through.
     *
     * @return how many workspaces were deleted (0 or 1)
     */
    int deleteWorkspacesOfMember(Long sharedProjectId, Long memberUserAccountId, Long actingUserAccountId);
}
