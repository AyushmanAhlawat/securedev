package com.securedev.backend.preview;

import com.securedev.backend.preview.dto.ProjectPreviewSettingRequest;
import com.securedev.backend.preview.dto.ProjectPreviewSettingResponse;
import com.securedev.backend.user.CurrentUserProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The project's app preview switch: members read it, the owner changes it. */
@RestController
@RequestMapping("/api/v1/projects/{sharedProjectId}/preview-settings")
public class ProjectPreviewSettingController {

    private final ProjectPreviewSettingService projectPreviewSettingService;
    private final CurrentUserProvider currentUserProvider;

    public ProjectPreviewSettingController(ProjectPreviewSettingService projectPreviewSettingService,
                                           CurrentUserProvider currentUserProvider) {
        this.projectPreviewSettingService = projectPreviewSettingService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    public ResponseEntity<ProjectPreviewSettingResponse> getPreviewSetting(@PathVariable Long sharedProjectId) {
        return ResponseEntity.ok(projectPreviewSettingService.getPreviewSetting(
                currentUserProvider.getCurrentUserAccountId(), sharedProjectId));
    }

    @PutMapping
    public ResponseEntity<ProjectPreviewSettingResponse> setPreviewSetting(
            @PathVariable Long sharedProjectId,
            @RequestBody(required = false) ProjectPreviewSettingRequest projectPreviewSettingRequest) {
        if (projectPreviewSettingRequest == null || projectPreviewSettingRequest.previewEnabled() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "previewEnabled (true or false) is required");
        }
        return ResponseEntity.ok(projectPreviewSettingService.setPreviewEnabled(
                currentUserProvider.getCurrentUserAccountId(), sharedProjectId,
                projectPreviewSettingRequest.previewEnabled()));
    }
}
