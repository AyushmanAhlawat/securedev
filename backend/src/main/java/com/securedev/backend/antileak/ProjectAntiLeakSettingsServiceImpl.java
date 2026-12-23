package com.securedev.backend.antileak;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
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

import java.util.ArrayList;
import java.util.List;

@Service
public class ProjectAntiLeakSettingsServiceImpl implements ProjectAntiLeakSettingsService {

    /** Protections that are always on (never settings): no downloads/export, files stay on the server, no .git in
     *  workspaces, server-side read limits, audit logging. */
    static final List<String> ALWAYS_ON = List.of("NO_DOWNLOADS", "FILES_STAY_ON_SERVER", "GIT_ISOLATION",
            "SERVER_READ_LIMITS", "AUDIT_LOGGING");
    /** Shown, not available yet (W5). */
    static final List<String> COMING_LATER = List.of("BLUR_ON_FOCUS_LOSS", "SCREENSHOT_DETECTION");

    private final ProjectAntiLeakSettingsRepository projectAntiLeakSettingsRepository;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final AuditService auditService;
    private final CompanyContext companyContext;
    private final PermissionService permissionService;
    private final AntiLeakProperties antiLeakProperties;

    public ProjectAntiLeakSettingsServiceImpl(ProjectAntiLeakSettingsRepository projectAntiLeakSettingsRepository,
                                              ProjectAccessPolicy projectAccessPolicy,
                                              AuditService auditService,
                                              CompanyContext companyContext,
                                              PermissionService permissionService,
                                              AntiLeakProperties antiLeakProperties) {
        this.antiLeakProperties = antiLeakProperties;
        this.permissionService = permissionService;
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
        ProjectAntiLeakSettingsResponse effective = getEffectiveProjectAntiLeakSettings(sharedProjectId);
        boolean canEdit = permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId,
                Permission.PROJECT_SETTINGS_MANAGE);
        return new ProjectAntiLeakSettingsResponse(effective.sharedProjectId(), effective.copyLineLimit(),
                effective.watermarkEnabled(), effective.bulkReadDetectionEnabled(), effective.bulkReadThreshold(), canEdit,
                effective.alwaysOn(), effective.comingLater(), effective.updatedAt());
    }

    @Override
    @Transactional
    public ProjectAntiLeakSettingsResponse updateProjectAntiLeakSettings(Long actingUserAccountId, Long sharedProjectId,
                                                                         UpdateProjectAntiLeakSettingsRequest request) {
        projectAccessPolicy.requireProjectMembership(actingUserAccountId, sharedProjectId);
        if (!permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId,
                Permission.PROJECT_SETTINGS_MANAGE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Your role does not allow changing the anti-leak settings");
        }
        ProjectAntiLeakSettingsResponse before = getEffectiveProjectAntiLeakSettings(sharedProjectId);
        ProjectAntiLeakSettings projectAntiLeakSettings = projectAntiLeakSettingsRepository
                .findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId)
                .orElseGet(() -> new ProjectAntiLeakSettings(companyContext.requireCompanyId(), sharedProjectId, request.copyLineLimit(),
                        request.watermarkEnabled(), actingUserAccountId));
        projectAntiLeakSettings.changeSettings(request.copyLineLimit(), request.watermarkEnabled(),
                request.bulkReadDetectionEnabled(), request.bulkReadThreshold(), actingUserAccountId);
        ProjectAntiLeakSettingsResponse after = toResponse(projectAntiLeakSettings, false);

        List<String> changes = new ArrayList<>();
        if (before.copyLineLimit() != after.copyLineLimit()) {
            changes.add("copyLineLimit " + before.copyLineLimit() + " -> " + after.copyLineLimit());
        }
        if (before.watermarkEnabled() != after.watermarkEnabled()) {
            changes.add("watermark " + onOff(before.watermarkEnabled()) + " -> " + onOff(after.watermarkEnabled()));
        }
        if (before.bulkReadDetectionEnabled() != after.bulkReadDetectionEnabled()) {
            changes.add("bulk-read detection " + onOff(before.bulkReadDetectionEnabled()) + " -> "
                    + onOff(after.bulkReadDetectionEnabled()));
        }
        if (before.bulkReadThreshold() != after.bulkReadThreshold()) {
            changes.add("bulk-read threshold " + before.bulkReadThreshold() + " -> " + after.bulkReadThreshold());
        }
        if (changes.isEmpty()) {
            return toResponse(projectAntiLeakSettings, true);
        }
        ProjectAntiLeakSettings savedSettings = projectAntiLeakSettingsRepository.saveAndFlush(projectAntiLeakSettings);
        auditService.recordAuditEvent(AuditEventType.ANTI_LEAK_SETTINGS_CHANGED, actingUserAccountId, sharedProjectId,
                String.join(", ", changes));
        return toResponse(savedSettings, true);
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectAntiLeakSettingsResponse getEffectiveProjectAntiLeakSettings(Long sharedProjectId) {
        return projectAntiLeakSettingsRepository.findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId)
                .map(settings -> toResponse(settings, false))
                .orElseGet(() -> new ProjectAntiLeakSettingsResponse(sharedProjectId,
                        ProjectAntiLeakSettings.DEFAULT_COPY_LINE_LIMIT, ProjectAntiLeakSettings.DEFAULT_WATERMARK_ENABLED,
                        true, antiLeakProperties.bulkReadDistinctFiles(), false, ALWAYS_ON, COMING_LATER, null));
    }

    @Override
    @Transactional(readOnly = true)
    public int bulkReadThresholdOf(Long sharedProjectId) {
        ProjectAntiLeakSettingsResponse settings = getEffectiveProjectAntiLeakSettings(sharedProjectId);
        return settings.bulkReadDetectionEnabled() ? settings.bulkReadThreshold() : 0;
    }

    private ProjectAntiLeakSettingsResponse toResponse(ProjectAntiLeakSettings settings, boolean canEdit) {
        return new ProjectAntiLeakSettingsResponse(settings.getSharedProjectId(), settings.getCopyLineLimit(),
                settings.isWatermarkEnabled(), settings.isBulkReadDetectionEnabled(),
                settings.getBulkReadThreshold() != null ? settings.getBulkReadThreshold() : antiLeakProperties.bulkReadDistinctFiles(),
                canEdit, ALWAYS_ON, COMING_LATER, settings.getUpdatedAt());
    }

    private static String onOff(boolean enabled) {
        return enabled ? "on" : "off";
    }
}
