package com.securedev.backend.antileak.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.securedev.backend.antileak.ProjectAntiLeakSettings;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.Map;

/**
 * Body of PUT /api/v1/projects/{id}/anti-leak-settings; copyLineLimit and watermarkEnabled required, the bulk-read
 * fields optional.
 *
 * @param unknownFields any other JSON field lands here and fails validation (400): Spring Boot's JSON
 *                      setting ignores unknown fields, and switching that globally would affect GitHub responses
 */
public record UpdateProjectAntiLeakSettingsRequest(
        @NotNull
        @Min(ProjectAntiLeakSettings.MIN_COPY_LINE_LIMIT)
        @Max(ProjectAntiLeakSettings.MAX_COPY_LINE_LIMIT)
        Integer copyLineLimit,
        @NotNull
        Boolean watermarkEnabled,
        /** Optional: null keeps the current value. */
        Boolean bulkReadDetectionEnabled,
        /** Optional: null keeps the current value. */
        @Min(ProjectAntiLeakSettings.MIN_BULK_READ_THRESHOLD)
        @Max(ProjectAntiLeakSettings.MAX_BULK_READ_THRESHOLD)
        Integer bulkReadThreshold,
        @JsonAnySetter @Size(max = 0) Map<String, Object> unknownFields
) {
}
