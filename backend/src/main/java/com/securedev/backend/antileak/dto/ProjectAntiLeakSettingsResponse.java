package com.securedev.backend.antileak.dto;

import java.time.Instant;
import java.util.List;

/**
 * A project's anti-leak settings as members see them; the server decides everything the settings tab shows.
 *
 * @param bulkReadThreshold the threshold in effect (the server's default while the project has none of its own)
 * @param canEdit           the caller holds project.settings.manage in this project
 * @param alwaysOn          protections that cannot be switched off (keys; the page names them)
 * @param comingLater       settings shown but not available yet (keys)
 * @param updatedAt         null while the project still uses the defaults
 */
public record ProjectAntiLeakSettingsResponse(
        Long sharedProjectId,
        int copyLineLimit,
        boolean watermarkEnabled,
        boolean bulkReadDetectionEnabled,
        int bulkReadThreshold,
        boolean canEdit,
        List<String> alwaysOn,
        List<String> comingLater,
        Instant updatedAt
) {
}
