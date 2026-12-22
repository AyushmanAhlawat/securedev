package com.securedev.backend.file.dto;

import java.time.Instant;

/**
 * Content of one workspace file, returned when the editor opens it.
 *
 * @param path         path relative to the workspace root (never a server path)
 * @param content      file text (UTF-8)
 * @param sizeBytes    file size in bytes
 * @param lastModified last change time
 * @param version      SHA-256 (hex) of the file's bytes; also the ETag. Send it back as If-Match (or
 *                     expectedVersion) when saving to detect edits made meanwhile
 */
public record FileContentResponse(
        String path,
        String content,
        long sizeBytes,
        Instant lastModified,
        String version
) {
}