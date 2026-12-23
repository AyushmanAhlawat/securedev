package com.securedev.backend.workspace;

/** Feature O3 (O3-G4): what a member may still do in one of their workspaces right now. */
public record WorkspaceAccessState(String workspaceId, Long sharedProjectId, Access access) {

    public enum Access {
        /** No project access any more (removed from the company or the project). */
        NONE,
        /** May look, may not change code (e.g. VIEWER). */
        READ_ONLY,
        WRITE
    }
}
