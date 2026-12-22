package com.securedev.backend.workspace;

import com.securedev.backend.git.WorkspaceGitLocation;

import java.nio.file.Path;

/**
 * Where workspaces live on the server: work trees under the workspace root, git data under the
 * git store root ("&lt;workspaceId&gt;.git"). All paths are internal: never send them to the browser or log them.
 */
public interface WorkspaceStorageLocator {

    /** Absolute work tree folder for a NEW workspace, e.g. ".../workspaces/ws-1a2b3c4d". */
    Path workTreePathOf(String workspaceId);

    /** Absolute git store of a workspace, e.g. ".../git-workspace-stores/ws-1a2b3c4d.git". */
    Path gitStorePathOf(String workspaceId);

    /** Store from the workspace id + the work tree saved for it. */
    WorkspaceGitLocation gitLocationOf(String workspaceId, Path workTreePath);

    /** True if the path is strictly inside the workspace root (never the root itself). */
    boolean isInsideWorkspaceRoot(Path path);

    /** True if the path is strictly inside the git store root (never the root itself). */
    boolean isInsideGitStoreRoot(Path path);
}
