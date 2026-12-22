package com.securedev.backend.antileak;

import com.securedev.backend.antileak.dto.ProjectAntiLeakSettingsResponse;
import com.securedev.backend.antileak.dto.UpdateProjectAntiLeakSettingsRequest;
import com.securedev.backend.user.CurrentUserProvider;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** GET: any member. PUT: owner only. */
@RestController
@RequestMapping("/api/v1/projects/{sharedProjectId}/anti-leak-settings")
public class ProjectAntiLeakSettingsController {

    private final ProjectAntiLeakSettingsService projectAntiLeakSettingsService;
    private final CurrentUserProvider currentUserProvider;

    public ProjectAntiLeakSettingsController(ProjectAntiLeakSettingsService projectAntiLeakSettingsService,
                                             CurrentUserProvider currentUserProvider) {
        this.projectAntiLeakSettingsService = projectAntiLeakSettingsService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    public ProjectAntiLeakSettingsResponse getProjectAntiLeakSettings(@PathVariable Long sharedProjectId) {
        return projectAntiLeakSettingsService.getProjectAntiLeakSettings(
                currentUserProvider.getCurrentUserAccountId(), sharedProjectId);
    }

    /** PUT body: {"copyLineLimit": 0-200, "watermarkEnabled": true|false} */
    @PutMapping
    public ProjectAntiLeakSettingsResponse updateProjectAntiLeakSettings(
            @PathVariable Long sharedProjectId,
            @Valid @RequestBody UpdateProjectAntiLeakSettingsRequest updateProjectAntiLeakSettingsRequest) {
        return projectAntiLeakSettingsService.updateProjectAntiLeakSettings(
                currentUserProvider.getCurrentUserAccountId(), sharedProjectId, updateProjectAntiLeakSettingsRequest);
    }
}
