package com.securedev.backend.file.dto;

/**
 * Body of POST /api/v1/workspaces/{workspaceId}/files/content?path=... (Feature C2).
 *
 * @param content the new file's text (UTF-8); omitted = an empty file
 */
public record CreateFileRequest(String content) {
}
