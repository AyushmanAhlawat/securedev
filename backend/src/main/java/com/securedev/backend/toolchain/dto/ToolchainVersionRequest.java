package com.securedev.backend.toolchain.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Map;

/**
 * One tool in PUT /api/v1/projects/{id}/toolchains, e.g. {"tool": "node", "version": "22"}.
 *
 * @param unknownFields any other JSON field fails validation (400)
 */
public record ToolchainVersionRequest(
        @NotBlank @Size(max = 16) String tool,
        @NotBlank @Size(max = 32) String version,
        @JsonAnySetter @Size(max = 0) Map<String, Object> unknownFields
) {
}
