package com.securedev.backend.workspace.dto;

/**
 * @param discardedFileCount   changed files that were restored to the last commit or removed
 * @param remainingChangeCount uncommitted changes left in the workspace
 */
public record DiscardChangesResponse(
        int discardedFileCount,
        int remainingChangeCount
) {
}
