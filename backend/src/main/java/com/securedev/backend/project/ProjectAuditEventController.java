package com.securedev.backend.project;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.audit.dto.AuditEventResponse;
import com.securedev.backend.user.CurrentUserProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** Owner-only view of a project's audit log. */
@RestController
@RequestMapping("/api/v1/projects/{sharedProjectId}/audit-events")
public class ProjectAuditEventController {

    private static final int DEFAULT_AUDIT_EVENT_COUNT = 100;
    private static final int MAX_AUDIT_EVENT_COUNT = 500;

    private final ProjectAccessPolicy projectAccessPolicy;
    private final AuditService auditService;
    private final CurrentUserProvider currentUserProvider;
    private final PermissionService permissionService;

    public ProjectAuditEventController(ProjectAccessPolicy projectAccessPolicy,
                                       AuditService auditService,
                                       CurrentUserProvider currentUserProvider,
                                       PermissionService permissionService) {
        this.permissionService = permissionService;
        this.projectAccessPolicy = projectAccessPolicy;
        this.auditService = auditService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    public List<AuditEventResponse> listProjectAuditEvents(
            @PathVariable Long sharedProjectId,
            @RequestParam(defaultValue = "" + DEFAULT_AUDIT_EVENT_COUNT) int limit) {
        Long actingUserAccountId = currentUserProvider.getCurrentUserAccountId();

        // 404 if not a member at all (hides the project), 403 if a member but not the owner.
        // Membership only: the owner can still read why a disabled project was disabled.
        projectAccessPolicy.requireProjectMembership(actingUserAccountId, sharedProjectId);
        if (!permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId, Permission.AUDIT_VIEW)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role does not allow viewing the audit log");
        }

        int safeAuditEventCount = Math.max(1, Math.min(limit, MAX_AUDIT_EVENT_COUNT));
        return auditService.listProjectAuditEvents(sharedProjectId, safeAuditEventCount);
    }
}