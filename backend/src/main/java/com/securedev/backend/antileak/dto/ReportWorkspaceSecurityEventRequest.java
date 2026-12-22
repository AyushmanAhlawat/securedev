package com.securedev.backend.antileak.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.securedev.backend.antileak.WorkspaceSecurityEventType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.Map;

/**
 * Body of POST /api/v1/workspaces/{id}/security-events. Only a fixed type and a count: no file content,
 * no free text. Unknown fields (e.g. "copiedText") make the request fail with 400.
 *
 * @param count         how many times it happened since the last report (1–1000)
 * @param unknownFields any other JSON field lands here and fails validation (400); its value is never stored
 */
public record ReportWorkspaceSecurityEventRequest(
        @NotNull WorkspaceSecurityEventType type,
        @NotNull @Min(1) @Max(1000) Integer count,
        @JsonAnySetter @Size(max = 0) Map<String, Object> unknownFields
) {
}
