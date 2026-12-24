package com.securedev.backend.testgate;

import com.securedev.backend.testgate.dto.ChangeTestGateModeRequest;
import com.securedev.backend.testgate.dto.ProjectTestsResponse;
import com.securedev.backend.user.CurrentUserProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Feature T: a project's tests — members read; project.settings.manage confirms the definition and sets the gate. */
@RestController
@RequestMapping("/api/v1/projects/{sharedProjectId}/tests")
public class ProjectTestController {

    private final ProjectTestService projectTestService;
    private final CurrentUserProvider currentUserProvider;

    public ProjectTestController(ProjectTestService projectTestService, CurrentUserProvider currentUserProvider) {
        this.projectTestService = projectTestService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    public ResponseEntity<ProjectTestsResponse> getProjectTests(@PathVariable Long sharedProjectId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(projectTestService.getProjectTests(currentUserProvider.getCurrentUserAccountId(), sharedProjectId));
    }

    /** Body: {commands: [...], folder?, timeoutMinutes?} (the services.yaml test section's rules). */
    @PutMapping
    public ProjectTestsResponse confirmTestDefinition(@PathVariable Long sharedProjectId,
                                                      @RequestBody Map<String, Object> rawDefinition) {
        return projectTestService.confirmTestDefinition(currentUserProvider.getCurrentUserAccountId(), sharedProjectId,
                rawDefinition);
    }

    @PutMapping("/gate-mode")
    public ProjectTestsResponse changeGateMode(@PathVariable Long sharedProjectId,
                                               @RequestBody ChangeTestGateModeRequest request) {
        return projectTestService.changeGateMode(currentUserProvider.getCurrentUserAccountId(), sharedProjectId,
                request == null ? null : request.mode());
    }
}
