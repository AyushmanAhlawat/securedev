package com.securedev.backend.antileak;

import com.securedev.backend.antileak.dto.ProjectAntiLeakSettingsResponse;
import com.securedev.backend.antileak.dto.UpdateProjectAntiLeakSettingsRequest;

/** Read (any member) and change (owner only) a project's anti-leak settings. */
public interface ProjectAntiLeakSettingsService {

    /**
     * The stored settings, or the defaults if the owner never changed them.
     *
     * @throws org.springframework.web.server.ResponseStatusException 404 if the caller is not a member
     */
    ProjectAntiLeakSettingsResponse getProjectAntiLeakSettings(Long actingUserAccountId, Long sharedProjectId);

    /**
     * Saves new settings and records ANTI_LEAK_SETTINGS_CHANGED (old → new values).
     * The request is already validated (copyLineLimit 0–200, both fields present).
     *
     * @throws org.springframework.web.server.ResponseStatusException 404 not a member, 403 not the owner
     */
    ProjectAntiLeakSettingsResponse updateProjectAntiLeakSettings(Long actingUserAccountId, Long sharedProjectId,
                                                                  UpdateProjectAntiLeakSettingsRequest request);

    /** Settings for internal use (no access check): stored values or the defaults. */
    ProjectAntiLeakSettingsResponse getEffectiveProjectAntiLeakSettings(Long sharedProjectId);
}
