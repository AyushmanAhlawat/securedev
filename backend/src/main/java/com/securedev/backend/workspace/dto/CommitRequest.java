package com.securedev.backend.workspace.dto;

import java.util.List;

/**
 * Body of POST /api/v1/workspaces/{workspaceId}/commits
 *
 * @param message 1-500 chars
 * @param paths   optional files/folders to commit; null or empty = all changes
 */
public record CommitRequest(
        String message,
        List<String> paths
) {
}
