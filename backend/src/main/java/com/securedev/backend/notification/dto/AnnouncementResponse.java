package com.securedev.backend.notification.dto;

import java.time.Instant;

/** One announcement of a project; title and body are plain text (render as text, never as HTML). */
public record AnnouncementResponse(
        Long announcementId,
        Long sharedProjectId,
        String category,
        String title,
        String body,
        Instant createdAt
) {
}
