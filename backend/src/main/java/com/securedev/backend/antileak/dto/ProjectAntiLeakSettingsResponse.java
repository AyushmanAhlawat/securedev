package com.securedev.backend.antileak.dto;

import java.time.Instant;

/**
 * A project's anti-leak settings as members see them.
 *
 * @param updatedAt null while the project still uses the defaults
 */
public record ProjectAntiLeakSettingsResponse(
        Long sharedProjectId,
        int copyLineLimit,
        boolean watermarkEnabled,
        Instant updatedAt
) {
}
