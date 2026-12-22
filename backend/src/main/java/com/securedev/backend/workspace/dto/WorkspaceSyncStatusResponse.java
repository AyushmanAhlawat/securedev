package com.securedev.backend.workspace.dto;

/**
 * How far a workspace is behind the project's default branch. Counts only: never file names.
 *
 * @param changedFilesTotal           files the default branch changed since this workspace split from it
 *                                    (at most 5,000 are counted)
 * @param changedFilesInYourFolder    of those, inside the caller's shared folder (= total for whole-project access)
 * @param uncommittedChangeCount      local changes; an update needs 0
 * @param buildFilesChanged           some of those local changes are read-only build files (discard them to update)
 */
public record WorkspaceSyncStatusResponse(
        String workspaceId,
        String currentBranchName,
        String defaultBranchName,
        int commitsBehind,
        int changedFilesTotal,
        int changedFilesInYourFolder,
        int uncommittedChangeCount,
        boolean buildFilesChanged
) {
}
