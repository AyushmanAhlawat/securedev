package com.securedev.backend.file.dto;

/**
 * Body of PUT /api/v1/workspaces/{workspaceId}/files/content?path=...
 *
 * @param content         new full text of the file (UTF-8)
 * @param expectedVersion optional: the version the editor opened; ignored when an If-Match header is sent
 */
public record SaveFileContentRequest(
        String content,
        String expectedVersion
) {
}