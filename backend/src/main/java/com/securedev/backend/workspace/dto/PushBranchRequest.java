package com.securedev.backend.workspace.dto;

/**
 * Optional body of POST /api/v1/workspaces/{workspaceId}/push
 *
 * @param branchName a branch the caller created in SecureDev; null/blank = the current branch
 */
public record PushBranchRequest(
        String branchName
) {
}
