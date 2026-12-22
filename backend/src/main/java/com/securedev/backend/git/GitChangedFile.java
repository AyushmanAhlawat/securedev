package com.securedev.backend.git;

/**
 * One uncommitted change in a workspace. Paths are workspace-relative with "/".
 *
 * @param previousPath only for renames/copies (the old path), otherwise null
 */
public record GitChangedFile(
        String path,
        String previousPath,
        GitChangeType changeType
) {
}
