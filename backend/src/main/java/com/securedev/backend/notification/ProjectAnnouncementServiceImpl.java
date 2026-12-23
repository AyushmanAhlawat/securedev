package com.securedev.backend.notification;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.notification.dto.AnnouncementResponse;
import com.securedev.backend.notification.dto.CreateAnnouncementRequest;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectAccessPolicy;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class ProjectAnnouncementServiceImpl implements ProjectAnnouncementService {

    private static final int MAX_LISTED_ANNOUNCEMENTS = 50;
    static final String PLAIN_TEXT_ONLY_MESSAGE = "Announcements must be plain text";

    private final ProjectAccessPolicy projectAccessPolicy;
    private final ProjectNotificationRepository projectNotificationRepository;
    private final AuditService auditService;
    private final CompanyContext companyContext;
    private final PermissionService permissionService;

    public ProjectAnnouncementServiceImpl(ProjectAccessPolicy projectAccessPolicy,
                                          ProjectNotificationRepository projectNotificationRepository,
                                          AuditService auditService,
                                          CompanyContext companyContext,
                                          PermissionService permissionService) {
        this.permissionService = permissionService;
        this.companyContext = companyContext;
        this.projectAccessPolicy = projectAccessPolicy;
        this.projectNotificationRepository = projectNotificationRepository;
        this.auditService = auditService;
    }

    @Override
    @Transactional
    public AnnouncementResponse postAnnouncement(Long actingUserAccountId, Long sharedProjectId,
                                                 CreateAnnouncementRequest createAnnouncementRequest) {
        requirePermitted(actingUserAccountId, sharedProjectId, "Your role does not allow you to post announcements");
        String title = requirePlainText(createAnnouncementRequest.title().strip(), false);
        String body = requirePlainText(createAnnouncementRequest.body().strip(), true);
        ProjectNotification announcement = projectNotificationRepository.save(
                ProjectNotification.announcement(companyContext.requireCompanyId(), sharedProjectId,
                        createAnnouncementRequest.category() == null ? AnnouncementCategory.NOTICE
                                : createAnnouncementRequest.category(), title, body, actingUserAccountId));
        auditService.recordAuditEvent(AuditEventType.ANNOUNCEMENT_POSTED, actingUserAccountId, sharedProjectId,
                "announcement #" + announcement.getProjectNotificationId());
        return toResponse(announcement);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AnnouncementResponse> listAnnouncements(Long actingUserAccountId, Long sharedProjectId) {
        projectAccessPolicy.requireProjectMembership(actingUserAccountId, sharedProjectId);
        return projectNotificationRepository.findByCompanyIdAndSharedProjectIdAndNotificationTypeOrderByProjectNotificationIdDesc(companyContext.requireCompanyId(), 
                        sharedProjectId, ProjectNotificationType.ANNOUNCEMENT, PageRequest.of(0, MAX_LISTED_ANNOUNCEMENTS))
                .stream()
                .map(ProjectAnnouncementServiceImpl::toResponse)
                .toList();
    }

    @Override
    @Transactional
    public void deleteAnnouncement(Long actingUserAccountId, Long sharedProjectId, Long announcementId) {
        requirePermitted(actingUserAccountId, sharedProjectId, "Your role does not allow you to delete announcements");
        ProjectNotification announcement = projectNotificationRepository.findByCompanyIdAndProjectNotificationId(companyContext.requireCompanyId(), announcementId)
                .filter(projectNotification -> projectNotification.getSharedProjectId().equals(sharedProjectId)
                        && projectNotification.getNotificationType() == ProjectNotificationType.ANNOUNCEMENT)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Announcement not found"));
        projectNotificationRepository.delete(announcement);
        auditService.recordAuditEvent(AuditEventType.ANNOUNCEMENT_DELETED, actingUserAccountId, sharedProjectId,
                "announcement #" + announcementId);
    }

    /** 404 for non-members (hides the project), 409 if disabled, 403 for members. */
    private void requirePermitted(Long actingUserAccountId, Long sharedProjectId, String forbiddenMessage) {
        projectAccessPolicy.requireProjectAccess(actingUserAccountId, sharedProjectId);
        if (!permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId,
                Permission.PROJECT_SETTINGS_MANAGE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, forbiddenMessage);
        }
    }

    /** No control characters (line breaks and tabs allowed in the body); never blank after trimming. */
    private static String requirePlainText(String text, boolean lineBreaksAllowed) {
        if (text.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, PLAIN_TEXT_ONLY_MESSAGE);
        }
        boolean hasForbiddenCharacter = text.codePoints().anyMatch(codePoint ->
                (Character.isISOControl(codePoint) || Character.getType(codePoint) == Character.FORMAT)
                        && !(lineBreaksAllowed && (codePoint == '\n' || codePoint == '\r' || codePoint == '\t')));
        if (hasForbiddenCharacter) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, PLAIN_TEXT_ONLY_MESSAGE);
        }
        return text;
    }

    private static AnnouncementResponse toResponse(ProjectNotification announcement) {
        return new AnnouncementResponse(announcement.getProjectNotificationId(), announcement.getSharedProjectId(),
                announcement.getCategory() == null ? null : announcement.getCategory().name(),
                announcement.getTitle(), announcement.getBody(), announcement.getCreatedAt());
    }
}
