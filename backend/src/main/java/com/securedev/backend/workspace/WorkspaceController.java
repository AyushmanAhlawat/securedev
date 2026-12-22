package com.securedev.backend.workspace;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.workspace.dto.CreateWorkspaceRequest;
import com.securedev.backend.workspace.dto.WorkspaceResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/workspaces")
public class WorkspaceController {

    private final WorkspaceService workspaceService;
    private final CurrentUserProvider currentUserProvider;
    private final AuditService auditService;

    public WorkspaceController(WorkspaceService workspaceService, CurrentUserProvider currentUserProvider, AuditService auditService) {
        this.workspaceService = workspaceService;
        this.currentUserProvider = currentUserProvider;
        this.auditService = auditService;
    }

    /**
     * POST /api/v1/workspaces {"sharedProjectId":1} → open (or create) MY workspace for that project.
     * 202 while it is being prepared in the background (poll GET /{workspaceId}), 200 when already READY.
     */
    @PostMapping
    public ResponseEntity<WorkspaceResponse> openWorkspace(@RequestBody CreateWorkspaceRequest createWorkspaceRequest) {
        if (createWorkspaceRequest == null || createWorkspaceRequest.sharedProjectId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "sharedProjectId is required");
        }
        Long actingUserAccountId = currentUserProvider.getCurrentUserAccountId();
        WorkspaceResponse openedWorkspace =
                workspaceService.openWorkspace(actingUserAccountId, createWorkspaceRequest.sharedProjectId());
        auditService.recordAuditEvent(AuditEventType.WORKSPACE_OPENED, actingUserAccountId,
                openedWorkspace.sharedProjectId(), openedWorkspace.workspaceId());
        HttpStatus responseStatus = WorkspaceStatus.CREATING.name().equals(openedWorkspace.status())
                ? HttpStatus.ACCEPTED
                : HttpStatus.OK;
        return ResponseEntity.status(responseStatus).body(openedWorkspace);
    }

    /** GET /api/v1/workspaces/{workspaceId} → current status (CREATING, READY or FAILED); 404 if not mine. */
    @GetMapping("/{workspaceId}")
    public ResponseEntity<WorkspaceResponse> getWorkspace(@PathVariable String workspaceId) {
        return ResponseEntity.ok(workspaceService.getWorkspace(
                currentUserProvider.getCurrentUserAccountId(), workspaceId));
    }
}