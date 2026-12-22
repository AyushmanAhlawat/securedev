package com.securedev.backend.notification.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.Map;

/**
 * POST /api/v1/me/notifications/read {"upToId": 42}: everything up to that id is read (in all your projects).
 *
 * @param unknownFields any other JSON field fails validation (400)
 */
public record MarkNotificationsReadRequest(
        @NotNull @Positive Long upToId,
        @JsonAnySetter @Size(max = 0) Map<String, Object> unknownFields
) {
}
