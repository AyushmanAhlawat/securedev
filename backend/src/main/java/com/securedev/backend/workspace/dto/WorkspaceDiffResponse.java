package com.securedev.backend.workspace.dto;

/**
 * Uncommitted changes as a unified diff.
 *
 * @param path      the requested path, or null for all changes
 * @param truncated true if the diff was too large and was cut
 */
public record WorkspaceDiffResponse(
        String path,
        String diffText,
        boolean truncated
) {
}
