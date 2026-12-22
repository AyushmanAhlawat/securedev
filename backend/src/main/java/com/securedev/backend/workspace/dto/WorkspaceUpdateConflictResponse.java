package com.securedev.backend.workspace.dto;

import java.util.List;

/**
 * 409 body when an update stopped on conflicts. The workspace was left exactly as before.
 *
 * @param conflictingPaths only paths inside the caller's shared folder (never anything outside it)
 */
public record WorkspaceUpdateConflictResponse(
        int status,
        String error,
        String message,
        String path,
        List<String> conflictingPaths
) {
}
