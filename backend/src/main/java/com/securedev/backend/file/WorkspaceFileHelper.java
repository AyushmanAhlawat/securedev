package com.securedev.backend.file;

import com.securedev.backend.workspace.WorkspaceAccessContext;

import java.time.Instant;
import java.util.List;

/**
 * Feature C2: every list, read, save and create runs INSIDE the workspace container as the workspace user, through
 * the image's file helper (docker/base/files-helper). Whatever links a terminal creates, nothing reaches outside
 * /workspace; writes never go through a link. The backend's own checks (scope, hidden names, build files) run first.
 *
 * @throws WorkspaceFileHelperException with the helper's outcome (the services turn it into fixed answers)
 */
public interface WorkspaceFileHelper {

    /** @param relativePath "" = the workspace folder */
    FolderListing listFolder(WorkspaceAccessContext workspaceAccessContext, String relativePath);

    FileRead readFile(WorkspaceAccessContext workspaceAccessContext, String relativePath);

    /** Atomic replace; with expectedVersion (SHA-256 hex, the ETag value) the check happens in the same run. */
    FileWritten saveFile(WorkspaceAccessContext workspaceAccessContext, String relativePath, byte[] content,
                         String expectedVersion);

    /** @param existingParents leading folders that must already exist (the user may not create them) */
    FileWritten createFile(WorkspaceAccessContext workspaceAccessContext, String relativePath, int existingParents,
                           byte[] content);

    /** @return the folders created, outermost first, the new folder last */
    List<String> createFolder(WorkspaceAccessContext workspaceAccessContext, String relativePath, int existingParents);

    /**
     * C2 Part 3: moves a file or folder to a new path (renameat2 RENAME_NOREPLACE: never replaces what is there; the
     * new path's folder must exist; no link anywhere, the entry itself included).
     *
     * @return true when a folder was moved
     */
    boolean renamePath(WorkspaceAccessContext workspaceAccessContext, String fromRelativePath, String toRelativePath);

    /**
     * C2 Part 3: deletes a file, an empty folder, or (recursive) a folder with everything in it, through directory
     * handles, never following a link; more than maxEntries inside: nothing is removed.
     */
    PathDeleted deletePath(WorkspaceAccessContext workspaceAccessContext, String relativePath, boolean recursive,
                           int maxEntries);

    /** @param removedEntries what was removed, the path itself included */
    record PathDeleted(boolean folder, int removedEntries) {
    }

    /** @param folder a real folder (a link to a folder is not one) */
    record FolderEntry(String name, boolean folder) {
    }

    /** @param resolvedPath where the folder really is (links inside the workspace followed), "" = workspace folder */
    record FolderListing(String resolvedPath, List<FolderEntry> entries) {
    }

    record FileRead(String resolvedPath, byte[] content, Instant lastModified) {
    }

    /** @param createdFolders missing parents the helper created, outermost first */
    record FileWritten(String version, Instant lastModified, List<String> createdFolders) {
    }
}
