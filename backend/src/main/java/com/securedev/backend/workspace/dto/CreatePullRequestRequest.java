package com.securedev.backend.workspace.dto;

/**
 * Body of POST /api/v1/workspaces/{workspaceId}/pull-requests
 *
 * @param title          1-256 chars
 * @param body           optional, max 10000 chars
 * @param branchName     head: a branch the caller created; null/blank = the current branch
 * @param baseBranchName optional; null/blank = the repo's default branch. Must exist on GitHub.
 * @param bypassReason   Feature T: why it is opened without passing tests (project.tests.bypass; audited)
 */
public record CreatePullRequestRequest(
        String title,
        String body,
        String branchName,
        String baseBranchName,
        String bypassReason
) {
}
