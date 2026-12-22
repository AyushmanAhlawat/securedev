package com.securedev.backend.workspace.dto;

/**
 * One uncommitted change, as shown to the browser.
 *
 * @param previousPath only for renames, otherwise null
 * @param changeType   MODIFIED, ADDED, DELETED, RENAMED, UNTRACKED or OTHER
 */
public record ChangedFileResponse(
        String path,
        String previousPath,
        String changeType
) {
}
