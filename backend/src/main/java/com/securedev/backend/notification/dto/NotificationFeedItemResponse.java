package com.securedev.backend.notification.dto;

import java.time.Instant;

/**
 * One feed item. Counts only, never file names.
 *
 * @param body                     announcements only (null for MAIN_UPDATED)
 * @param commitCount              MAIN_UPDATED only; null if unknown
 * @param totalChangedFiles        MAIN_UPDATED only (at most 5,000 counted); null if unknown
 * @param changedFilesInYourFolder MAIN_UPDATED only, computed for the caller (= total for whole-project access)
 */
public record NotificationFeedItemResponse(
        Long id,
        Long sharedProjectId,
        String type,
        String category,
        String title,
        String body,
        Integer commitCount,
        Integer totalChangedFiles,
        Integer changedFilesInYourFolder,
        Instant createdAt,
        boolean read
) {
}
