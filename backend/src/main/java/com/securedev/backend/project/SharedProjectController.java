package com.securedev.backend.project;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.project.dto.ConnectSharedProjectRequest;
import com.securedev.backend.project.dto.SharedProjectResponse;
import com.securedev.backend.user.CurrentUserProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/projects")
public class SharedProjectController {

    private final SharedProjectService sharedProjectService;
    private final CurrentUserProvider currentUserProvider;
    private final AuditService auditService;

    public SharedProjectController(SharedProjectService sharedProjectService,
                                   CurrentUserProvider currentUserProvider,
                                   AuditService auditService) {
        this.sharedProjectService = sharedProjectService;
        this.currentUserProvider = currentUserProvider;
        this.auditService = auditService;
    }

    /** POST /api/v1/projects → connect a repo; caller becomes OWNER. */
    @PostMapping
    public ResponseEntity<SharedProjectResponse> connectSharedProject(
            @RequestBody ConnectSharedProjectRequest connectSharedProjectRequest) {
        Long actingUserAccountId = currentUserProvider.getCurrentUserAccountId();
        SharedProjectResponse connectedSharedProject =
                sharedProjectService.connectSharedProject(actingUserAccountId, connectSharedProjectRequest);
        auditService.recordAuditEvent(AuditEventType.PROJECT_CONNECTED, actingUserAccountId,
                connectedSharedProject.sharedProjectId(), connectedSharedProject.githubRepoFullName());
        return ResponseEntity.status(HttpStatus.CREATED).body(connectedSharedProject);
    }

    /** GET /api/v1/projects → projects I own or was invited to. */
    @GetMapping
    public ResponseEntity<List<SharedProjectResponse>> listMySharedProjects() {
        return ResponseEntity.ok(
                sharedProjectService.listMySharedProjects(currentUserProvider.getCurrentUserAccountId()));
    }

    /** GET /api/v1/projects/{sharedProjectId} → 404 if missing or not a member. */
    @GetMapping("/{sharedProjectId}")
    public ResponseEntity<SharedProjectResponse> getSharedProject(@PathVariable Long sharedProjectId) {
        return ResponseEntity.ok(
                sharedProjectService.getSharedProjectForMember(
                        currentUserProvider.getCurrentUserAccountId(), sharedProjectId));
    }
}