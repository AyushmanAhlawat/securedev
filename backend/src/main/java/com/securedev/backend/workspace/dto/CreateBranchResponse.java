package com.securedev.backend.workspace.dto;

/** The branch that was created and checked out in the workspace. */
public record CreateBranchResponse(
        String branchName,
        String baseBranchName
) {
}
