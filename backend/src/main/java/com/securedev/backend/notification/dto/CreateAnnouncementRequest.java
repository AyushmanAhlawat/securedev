package com.securedev.backend.notification.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Map;

/**
 * POST /api/v1/projects/{id}/announcements {"title":"...","body":"..."}. Plain text only.
 *
 * @param title         1–120 characters
 * @param body          1–2000 characters
 * @param unknownFields any other JSON field fails validation (400)
 */
public record CreateAnnouncementRequest(
        @NotBlank @Size(max = 120) String title,
        @NotBlank @Size(max = 2000) String body,
        @JsonAnySetter @Size(max = 0) Map<String, Object> unknownFields
) {
}
