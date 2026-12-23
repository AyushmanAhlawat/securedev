package com.securedev.backend.projectservices;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.project.ProjectAccessPolicy;
import com.securedev.backend.projectservices.dto.WorkspaceServicesStatusResponse;
import com.securedev.backend.projectservices.dto.WorkspaceSetupLogResponse;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceOwnership;
import com.securedev.backend.workspace.WorkspaceService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** A workspace's project services status and setup log. Never cached. */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}")
public class WorkspaceServicesController {

    private final WorkspaceService workspaceService;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final WorkspaceServicesRunner workspaceServicesRunner;
    private final WorkspaceSetupRunner workspaceSetupRunner;
    private final CurrentUserProvider currentUserProvider;
    private final WorkspaceSetupRerunService workspaceSetupRerunService;
    private final PermissionService permissionService;

    public WorkspaceServicesController(WorkspaceService workspaceService, ProjectAccessPolicy projectAccessPolicy,
                                       WorkspaceServicesRunner workspaceServicesRunner,
                                       WorkspaceSetupRunner workspaceSetupRunner,
                                       CurrentUserProvider currentUserProvider,
                                       WorkspaceSetupRerunService workspaceSetupRerunService,
                                       PermissionService permissionService) {
        this.permissionService = permissionService;
        this.workspaceSetupRerunService = workspaceSetupRerunService;
        this.workspaceService = workspaceService;
        this.projectAccessPolicy = projectAccessPolicy;
        this.workspaceServicesRunner = workspaceServicesRunner;
        this.workspaceSetupRunner = workspaceSetupRunner;
        this.currentUserProvider = currentUserProvider;
    }

    /** The workspace's own user: why a service is missing (fixed reasons; never logs or env values). */
    @GetMapping("/services-status")
    public ResponseEntity<WorkspaceServicesStatusResponse> getServicesStatus(@PathVariable String workspaceId) {
        WorkspaceAccessContext workspaceAccessContext =
                workspaceService.requireWorkspaceAccess(currentUserProvider.getCurrentUserAccountId(), workspaceId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(workspaceServicesRunner.servicesStatus(
                workspaceId, workspaceAccessContext.projectAccessGrant().sharedProjectId()));
    }

    /** The workspace's own user AND the project owner; everyone else 404 (the workspace is not revealed). */
    @GetMapping("/setup-log")
    public ResponseEntity<WorkspaceSetupLogResponse> getSetupLog(@PathVariable String workspaceId) {
        Long actingUserAccountId = currentUserProvider.getCurrentUserAccountId();
        WorkspaceOwnership workspaceOwnership = workspaceService.findWorkspaceOwnership(workspaceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found"));
        boolean workspaceUser = workspaceOwnership.userAccountId().equals(actingUserAccountId);
        if (workspaceUser) {
            // Same checks as every workspace route (still a member, workspace READY, …).
            workspaceService.requireWorkspaceAccess(actingUserAccountId, workspaceId);
        } else if (!isProjectOwner(actingUserAccountId, workspaceOwnership.sharedProjectId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(workspaceSetupRunner.setupLog(workspaceId));
    }

    /**
     * Feature C2: "Run setup again" (the workspace's own user; others 404). 202: the run started in the background;
     * follow it with GET …/setup-log.
     */
    @PostMapping("/setup-runs")
    public ResponseEntity<WorkspaceSetupLogResponse> requestSetupRerun(@PathVariable String workspaceId) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).cacheControl(CacheControl.noStore()).body(
                workspaceSetupRerunService.requestRerun(currentUserProvider.getCurrentUserAccountId(), workspaceId));
    }

    private boolean isProjectOwner(Long actingUserAccountId, Long sharedProjectId) {
        try {
            projectAccessPolicy.requireProjectMembership(actingUserAccountId, sharedProjectId);
            return permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId,
                    Permission.PROJECT_SERVICES_CONFIRM);
        } catch (ResponseStatusException notAMember) {
            return false;
        }
    }
}
