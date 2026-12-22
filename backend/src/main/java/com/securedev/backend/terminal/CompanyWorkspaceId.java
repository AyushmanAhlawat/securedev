package com.securedev.backend.terminal;

/** Feature O1: a workspace named together with its company, for system jobs that work across companies. */
public record CompanyWorkspaceId(Long companyId, String workspaceId) {
}
