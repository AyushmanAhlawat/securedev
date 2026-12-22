package com.securedev.backend.antileak;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.antileak.dto.ProjectAntiLeakSettingsResponse;
import com.securedev.backend.antileak.dto.UpdateProjectAntiLeakSettingsRequest;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectAccessPolicy;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ProjectAntiLeakSettingsServiceImpl implements ProjectAntiLeakSettingsService {

    private final ProjectAntiLeakSettingsRepository projectAntiLeakSettingsRepository;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final AuditService auditService;
    private final CompanyContext companyContext;

    public ProjectAntiLeakSettingsServiceImpl(ProjectAntiLeakSettingsRepository projectAntiLeakSettingsRepository,
                                              ProjectAccessPolicy projectAccessPolicy,
                                              AuditService auditService,
                                              CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.projectAntiLeakSettingsRepository = projectAntiLeakSettingsRepository;
        this.projectAccessPolicy = projectAccessPolicy;
        this.auditService = auditService;
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectAntiLeakSettingsResponse getProjectAntiLeakSettings(Long actingUserAccountId, Long sharedProjectId) {
        // Membership only (like the audit log): settings stay readable while a project is disabled.
        projectAccessPolicy.requireProjectMembership(actingUserAccountId, sharedProjectId);
        return getEffectiveProjectAntiLeakSettings(sharedProjectId);
    }

    @Override
    @Transactional
    public ProjectAntiLeakSettingsResponse updateProjectAntiLeakSettings(Long actingUserAccountId, Long sharedProjectId,
                                                                         UpdateProjectAntiLeakSettingsRequest request) {
        ProjectAccessGrant projectAccessGrant =
                projectAccessPolicy.requireProjectMembership(actingUserAccountId, sharedProjectId);
        if (!projectAccessGrant.isOwner()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only the project owner can change the anti-leak settings");
        }
        ProjectAntiLeakSettingsResponse previousSettings = getEffectiveProjectAntiLeakSettings(sharedProjectId);
        ProjectAntiLeakSettings projectAntiLeakSettings = projectAntiLeakSettingsRepository
                .findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId)
                .orElseGet(() -> new ProjectAntiLeakSettings(companyContext.requireCompanyId(), sharedProjectId, request.copyLineLimit(),
                        request.watermarkEnabled(), actingUserAccountId));
        projectAntiLeakSettings.changeSettings(request.copyLineLimit(), request.watermarkEnabled(), actingUserAccountId);
        ProjectAntiLeakSettings savedSettings = projectAntiLeakSettingsRepository.saveAndFlush(projectAntiLeakSettings);

        auditService.recordAuditEvent(AuditEventType.ANTI_LEAK_SETTINGS_CHANGED, actingUserAccountId, sharedProjectId,
                "copyLineLimit " + previousSettings.copyLineLimit() + " -> " + savedSettings.getCopyLineLimit()
                        + ", watermark " + onOff(previousSettings.watermarkEnabled())
                        + " -> " + onOff(savedSettings.isWatermarkEnabled()));
        return toResponse(savedSettings);
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectAntiLeakSettingsResponse getEffectiveProjectAntiLeakSettings(Long sharedProjectId) {
        return projectAntiLeakSettingsRepository.findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId)
                .map(ProjectAntiLeakSettingsServiceImpl::toResponse)
                .orElseGet(() -> new ProjectAntiLeakSettingsResponse(sharedProjectId,
                        ProjectAntiLeakSettings.DEFAULT_COPY_LINE_LIMIT,
                        ProjectAntiLeakSettings.DEFAULT_WATERMARK_ENABLED, null));
    }

    private static ProjectAntiLeakSettingsResponse toResponse(ProjectAntiLeakSettings projectAntiLeakSettings) {
        return new ProjectAntiLeakSettingsResponse(projectAntiLeakSettings.getSharedProjectId(),
                projectAntiLeakSettings.getCopyLineLimit(), projectAntiLeakSettings.isWatermarkEnabled(),
                projectAntiLeakSettings.getUpdatedAt());
    }

    private static String onOff(boolean enabled) {
        return enabled ? "on" : "off";
    }
}
