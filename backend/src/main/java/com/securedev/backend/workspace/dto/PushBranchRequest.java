package com.securedev.backend.workspace.dto;

/**
 * Optional body of POST /api/v1/workspaces/{workspaceId}/push
 *
 * @param branchName   a branch the caller created in SecureDev; null/blank = the current branch
 * @param bypassReason Feature T: why it goes out without passing tests (project.tests.bypass; audited)
 */
public record PushBranchRequest(
        String branchName,
        String bypassReason
) {
}
