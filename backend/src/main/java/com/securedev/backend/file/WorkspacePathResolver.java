package com.securedev.backend.file;

import com.securedev.backend.workspace.WorkspaceAccessContext;

/**
 * Checks user-supplied relative paths: inside the workspace AND inside the caller's shared folder. All file features
 * must go through this. Feature C2: these checks never touch the disk; the file helper does the disk work inside the
 * workspace container, and what it reached through a link is checked again here.
 */
public interface WorkspacePathResolver {

    /**
     * Checks the CURRENT user may use this workspace; returns its real root + access grant.
     *
     * @throws org.springframework.web.server.ResponseStatusException 401/404/409
     */
    WorkspaceAccessContext resolveWorkspaceAccess(String workspaceId);

    /**
     * For a list or read: relative, no escape, no hidden name, visible to the user, valid syntax.
     *
     * @return the normalized workspace-relative path ("" = the workspace folder, for null/blank)
     * @throws org.springframework.web.server.ResponseStatusException 400 absolute / "../" / invalid; 403 outside
     *         the shared folder; 404 hidden
     */
    String requireReadablePath(WorkspaceAccessContext workspaceAccessContext, String relativePath);

    /**
     * Where a read or list really ended (the helper followed links inside the workspace): it must also be visible
     * to the user and not hidden.
     *
     * @throws org.springframework.web.server.ResponseStatusException 403 outside the shared folder; 404 hidden
     */
    void requireReadableResolvedPath(WorkspaceAccessContext workspaceAccessContext, String resolvedRelativePath);

    /**
     * For a SAVE: the read checks, then 403 for a folder member's read-only build file or a path outside the shared
     * folder.
     *
     * @return the normalized workspace-relative path
     */
    String requireSavablePath(WorkspaceAccessContext workspaceAccessContext, String relativePath);

    /**
     * Feature C2, for a CREATE: the same checks as a save for a path that does not exist yet (409 for the workspace
     * folder itself). The folders a user may not create (those leading to a member's shared folder) must exist.
     */
    NewWorkspacePath requireCreatablePath(WorkspaceAccessContext workspaceAccessContext, String relativePath);

    /**
     * C2 Part 3, for what a RENAME moves or a DELETE removes: a save's checks, and never the workspace folder itself
     * (400) or a folder member's shared folder itself (403 and ACCESS_DENIED).
     *
     * @return the normalized workspace-relative path
     */
    String requireMovablePath(WorkspaceAccessContext workspaceAccessContext, String relativePath);

    /** The helper found a folder missing that the user may not create: 403 and ACCESS_DENIED, as a save. */
    void denyMissingParent(WorkspaceAccessContext workspaceAccessContext, NewWorkspacePath newWorkspacePath);

    /**
     * @param relativePath    workspace-relative, "/"-separated (safe to send and audit)
     * @param existingParents leading folders that must already exist (outside what the user may write)
     */
    record NewWorkspacePath(String relativePath, int existingParents) {
    }

    /** True if the path is inside the shared folder, a parent folder leading to it, or a read-only build file. */
    boolean isVisibleToMember(WorkspaceAccessContext workspaceAccessContext, String normalizedRelativePath);

    /** True for names never exposed to users: ".git" and "node_modules". */
    boolean isHiddenEntryName(String entryName);
}
