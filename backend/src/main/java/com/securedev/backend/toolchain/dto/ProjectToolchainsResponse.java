package com.securedev.backend.toolchain.dto;

import java.util.List;
import java.util.Map;

/**
 * GET/PUT /api/v1/projects/{id}/toolchains.
 *
 * @param toolchainReady   every confirmed version is READY (workspace terminals can start)
 * @param approvedVersions what the owner may pick from (admin config)
 */
public record ProjectToolchainsResponse(
        Long sharedProjectId,
        List<ConfirmedToolchainResponse> confirmed,
        List<ProposedToolchainResponse> proposed,
        boolean tauriImageEnabled,
        boolean toolchainReady,
        Map<String, List<String>> approvedVersions
) {
}
