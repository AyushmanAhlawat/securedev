package com.securedev.backend.workspace;

/**
 * One-time move of workspaces created before Feature H (".git" folder inside the work tree)
 * to the new layout (git data in the git store root). Uncommitted work stays where it is.
 */
public interface WorkspaceGitStoreMigration {

    /**
     * For each READY workspace whose work tree has a ".git" FOLDER: move it to the store and check it with
     * `git status`. On any failure the folder is moved back and the workspace becomes FAILED.
     * Nothing is ever deleted. Logs counts only (no paths).
     *
     * @return how many workspaces were migrated and how many failed
     */
    WorkspaceGitStoreMigrationResult migrateLegacyWorkspaces();

    /**
     * Feature I2: adds "node_modules/" to the git exclude of every READY workspace created before it.
     * Idempotent; failures are logged (counts only) and never stop the others.
     *
     * @return how many workspaces were checked successfully
     */
    int excludeDependencyFoldersInExistingWorkspaces();

    /** Counts of one migration run. */
    record WorkspaceGitStoreMigrationResult(int migratedWorkspaceCount, int failedWorkspaceCount) {
    }
}
