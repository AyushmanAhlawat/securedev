package com.securedev.backend.preview;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.preview.dto.ProjectPreviewSettingResponse;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectAccessPolicy;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.project.SharedProjectRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ProjectPreviewSettingServiceImpl implements ProjectPreviewSettingService {

    private final ProjectAccessPolicy projectAccessPolicy;
    private final SharedProjectRepository sharedProjectRepository;
    private final AuditService auditService;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final CompanyContext companyContext;
    private final PermissionService permissionService;

    public ProjectPreviewSettingServiceImpl(ProjectAccessPolicy projectAccessPolicy,
                                            SharedProjectRepository sharedProjectRepository, AuditService auditService,
                                            ApplicationEventPublisher applicationEventPublisher,
                                            CompanyContext companyContext,
                                            PermissionService permissionService) {
        this.permissionService = permissionService;
        this.companyContext = companyContext;
        this.projectAccessPolicy = projectAccessPolicy;
        this.sharedProjectRepository = sharedProjectRepository;
        this.auditService = auditService;
        this.applicationEventPublisher = applicationEventPublisher;
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectPreviewSettingResponse getPreviewSetting(Long actingUserAccountId, Long sharedProjectId) {
        projectAccessPolicy.requireProjectAccess(actingUserAccountId, sharedProjectId);
        return new ProjectPreviewSettingResponse(sharedProjectId, isPreviewEnabled(sharedProjectId));
    }

    @Override
    @Transactional
    public ProjectPreviewSettingResponse setPreviewEnabled(Long actingUserAccountId, Long sharedProjectId,
                                                           boolean previewEnabled) {
        projectAccessPolicy.requireProjectAccess(actingUserAccountId, sharedProjectId);
        if (!permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId,
                Permission.PROJECT_PREVIEW_MANAGE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role does not allow changing app preview");
        }
        SharedProject sharedProject = sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
        if (sharedProject.isPreviewEnabled() != previewEnabled) {
            sharedProject.setPreviewEnabled(previewEnabled);
            sharedProjectRepository.save(sharedProject);
            auditService.recordAuditEvent(AuditEventType.PREVIEW_SETTING_CHANGED, actingUserAccountId, sharedProjectId,
                    previewEnabled ? "preview turned on" : "preview turned off");
            applicationEventPublisher.publishEvent(new ProjectPreviewSettingChangedEvent(sharedProjectId, previewEnabled));
        }
        return new ProjectPreviewSettingResponse(sharedProjectId, previewEnabled);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isPreviewEnabled(Long sharedProjectId) {
        return sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId).map(SharedProject::isPreviewEnabled).orElse(false);
    }
}
