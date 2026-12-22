package com.securedev.backend.workspace.dto;

/**
 * Body of POST /api/v1/workspaces/{workspaceId}/branches
 *
 * @param name short name only, e.g. "fix-login"; the server builds "securedev/&lt;login&gt;/fix-login"
 */
public record CreateBranchRequest(
        String name
) {
}
