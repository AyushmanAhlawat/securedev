package com.securedev.backend.toolchain.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * Body of PUT /api/v1/projects/{id}/toolchains: the full confirmed list (replaces the previous one).
 * {"toolchains": [{"tool": "node", "version": "22"}, {"tool": "pnpm", "version": "9"}], "tauriImageEnabled": false}
 *
 * @param unknownFields any other JSON field fails validation (400)
 */
public record UpdateProjectToolchainsRequest(
        @NotNull @Size(max = 4) List<@Valid @NotNull ToolchainVersionRequest> toolchains,
        @NotNull Boolean tauriImageEnabled,
        @JsonAnySetter @Size(max = 0) Map<String, Object> unknownFields
) {
}
