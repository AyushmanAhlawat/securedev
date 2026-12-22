package com.securedev.backend.workspace.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * POST /api/v1/workspaces/{id}/changes/discard {"paths":["src/App.java","package.json"]}.
 *
 * @param paths         files or folders whose uncommitted changes are thrown away (1–100)
 * @param unknownFields any other JSON field fails validation (400)
 */
public record DiscardChangesRequest(
        @NotNull @Size(min = 1, max = 100) List<@NotBlank String> paths,
        @JsonAnySetter @Size(max = 0) Map<String, Object> unknownFields
) {
}
