package com.securedev.backend.notification;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.notification.dto.NotificationFeedItemResponse;
import com.securedev.backend.notification.dto.NotificationFeedResponse;
import com.securedev.backend.notification.dto.UnreadNotificationCountResponse;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectAccessPolicy;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.UserAccountRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class UserNotificationFeedServiceImpl implements UserNotificationFeedService {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 50;

    private final ProjectNotificationRepository projectNotificationRepository;
    private final ProjectNotificationChangedPathRepository projectNotificationChangedPathRepository;
    private final UserNotificationReadMarkerRepository userNotificationReadMarkerRepository;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final CompanyContext companyContext;
    private final PermissionService permissionService;
    private final UserAccountRepository userAccountRepository;
    private final SharedProjectRepository sharedProjectRepository;

    public UserNotificationFeedServiceImpl(ProjectNotificationRepository projectNotificationRepository,
                                           ProjectNotificationChangedPathRepository projectNotificationChangedPathRepository,
                                           UserNotificationReadMarkerRepository userNotificationReadMarkerRepository,
                                           ProjectAccessPolicy projectAccessPolicy,
                                           CompanyContext companyContext, PermissionService permissionService,
                                           UserAccountRepository userAccountRepository,
                                           SharedProjectRepository sharedProjectRepository) {
        this.companyContext = companyContext;
        this.permissionService = permissionService;
        this.userAccountRepository = userAccountRepository;
        this.sharedProjectRepository = sharedProjectRepository;
        this.projectNotificationRepository = projectNotificationRepository;
        this.projectNotificationChangedPathRepository = projectNotificationChangedPathRepository;
        this.userNotificationReadMarkerRepository = userNotificationReadMarkerRepository;
        this.projectAccessPolicy = projectAccessPolicy;
    }

    @Override
    @Transactional(readOnly = true)
    public NotificationFeedResponse getNotificationFeed(Long actingUserAccountId, Long beforeId, Integer limit) {
        int pageSize = requirePageSize(limit);
        if (beforeId != null && beforeId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid value for parameter: beforeId");
        }
        Map<Long, ProjectAccessGrant> grantsByProject = grantsByProjectOf(actingUserAccountId);
        if (grantsByProject.isEmpty()) {
            return new NotificationFeedResponse(List.of(), null);
        }
        List<ProjectNotification> feedPage = projectNotificationRepository.findFeedPage(companyContext.requireCompanyId(), 
                grantsByProject.keySet(), beforeId, PageRequest.of(0, pageSize));
        Map<Long, Long> lastReadByProject = lastReadByProject(actingUserAccountId, grantsByProject);
        List<NotificationFeedItemResponse> feedItems = feedPage.stream()
                .map(projectNotification -> toFeedItem(projectNotification,
                        grantsByProject.get(projectNotification.getSharedProjectId()),
                        lastReadByProject.getOrDefault(projectNotification.getSharedProjectId(), 0L)))
                .toList();
        Long nextBeforeId = feedPage.size() == pageSize ? feedPage.getLast().getProjectNotificationId() : null;
        return new NotificationFeedResponse(feedItems, nextBeforeId);
    }

    @Override
    @Transactional(readOnly = true)
    public UnreadNotificationCountResponse getUnreadNotificationCount(Long actingUserAccountId) {
        Map<Long, ProjectAccessGrant> grantsByProject = grantsByProjectOf(actingUserAccountId);
        Map<Long, Long> lastReadByProject = lastReadByProject(actingUserAccountId, grantsByProject);
        long unreadCount = 0;
        for (Long sharedProjectId : grantsByProject.keySet()) {
            unreadCount += projectNotificationRepository.countUnreadForUser(companyContext.requireCompanyId(), 
                    sharedProjectId, lastReadByProject.getOrDefault(sharedProjectId, 0L), actingUserAccountId);
        }
        return new UnreadNotificationCountResponse(unreadCount);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Long> getUnreadCountsByProject(Long actingUserAccountId) {
        Map<Long, ProjectAccessGrant> grantsByProject = grantsByProjectOf(actingUserAccountId);
        Map<Long, Long> lastReadByProject = lastReadByProject(actingUserAccountId, grantsByProject);
        Map<Long, Long> unreadByProject = new java.util.HashMap<>();
        for (Long sharedProjectId : grantsByProject.keySet()) {
            unreadByProject.put(sharedProjectId, projectNotificationRepository.countUnreadForUser(
                    companyContext.requireCompanyId(), sharedProjectId, lastReadByProject.getOrDefault(sharedProjectId, 0L),
                    actingUserAccountId));
        }
        return unreadByProject;
    }

    @Override
    @Transactional
    public UnreadNotificationCountResponse markNotificationsRead(Long actingUserAccountId, Long upToId) {
        Map<Long, ProjectAccessGrant> grantsByProject = grantsByProjectOf(actingUserAccountId);
        Map<Long, UserNotificationReadMarker> markersByProject = userNotificationReadMarkerRepository
                .findAllByCompanyIdAndUserAccountIdAndSharedProjectIdIn(companyContext.requireCompanyId(), actingUserAccountId, grantsByProject.keySet()).stream()
                .collect(Collectors.toMap(UserNotificationReadMarker::getSharedProjectId, Function.identity()));
        for (Long sharedProjectId : grantsByProject.keySet()) {
            UserNotificationReadMarker readMarker = markersByProject.computeIfAbsent(sharedProjectId,
                    projectId -> new UserNotificationReadMarker(companyContext.requireCompanyId(), actingUserAccountId, projectId));
            readMarker.markReadUpTo(upToId);
        }
        userNotificationReadMarkerRepository.saveAll(markersByProject.values());
        return getUnreadNotificationCount(actingUserAccountId);
    }

    private NotificationFeedItemResponse toFeedItem(ProjectNotification projectNotification,
                                                    ProjectAccessGrant projectAccessGrant, long lastReadNotificationId) {
        boolean defaultBranchUpdate = projectNotification.getNotificationType() == ProjectNotificationType.MAIN_UPDATED;
        return new NotificationFeedItemResponse(
                projectNotification.getProjectNotificationId(),
                projectNotification.getSharedProjectId(),
                projectNotification.getNotificationType().name(),
                projectNotification.getCategory() == null ? null : projectNotification.getCategory().name(),
                projectNotification.getTitle(),
                defaultBranchUpdate ? null : projectNotification.getBody(),
                projectNotification.getCommitCount(),
                projectNotification.getTotalChangedFiles(),
                defaultBranchUpdate ? changedFilesInFolderOf(projectNotification, projectAccessGrant) : null,
                projectNotification.getCreatedAt(),
                projectNotification.getProjectNotificationId() <= lastReadNotificationId
                        || projectAccessGrant.userAccountId().equals(projectNotification.getCreatedByUserAccountId()));
    }

    /** Whole-project access sees every change; a folder member gets a count of their folder only. */
    private Integer changedFilesInFolderOf(ProjectNotification projectNotification, ProjectAccessGrant projectAccessGrant) {
        String sharedFolderPath = projectAccessGrant.sharedFolderPath();
        if (sharedFolderPath == null || projectNotification.getTotalChangedFiles() == null) {
            return projectNotification.getTotalChangedFiles();
        }
        return (int) projectNotificationChangedPathRepository.countInFolder(companyContext.requireCompanyId(), projectNotification.getProjectNotificationId(),
                sharedFolderPath, escapeLikePattern(sharedFolderPath) + "/%");
    }

    /** "!" is the escape character in the repository query. */
    static String escapeLikePattern(String literalText) {
        return literalText.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    /**
     * The projects whose updates the user gets: their memberships, and (Home-G2) every company project for holders of
     * projects.manage, seen whole-project like on Home.
     */
    private Map<Long, ProjectAccessGrant> grantsByProjectOf(Long actingUserAccountId) {
        Map<Long, ProjectAccessGrant> grantsByProject = new HashMap<>(projectAccessPolicy
                .listProjectAccessGrantsOfUser(actingUserAccountId).stream()
                .collect(Collectors.toMap(ProjectAccessGrant::sharedProjectId, Function.identity(),
                        (firstGrant, secondGrant) -> firstGrant)));
        Long companyId = companyContext.requireCompanyId();
        boolean managesAllProjects = userAccountRepository.findByCompanyIdAndUserAccountId(companyId, actingUserAccountId)
                .map(userAccount -> permissionService.has(userAccount, Permission.PROJECTS_MANAGE)).orElse(false);
        if (managesAllProjects) {
            for (SharedProject project : sharedProjectRepository.findAllByCompanyIdOrderByGithubRepoOwnerAscGithubRepoNameAsc(companyId)) {
                grantsByProject.putIfAbsent(project.getSharedProjectId(), new ProjectAccessGrant(project.getSharedProjectId(),
                        actingUserAccountId, null, null, List.of(), false));
            }
        }
        return grantsByProject;
    }

    private Map<Long, Long> lastReadByProject(Long actingUserAccountId, Map<Long, ProjectAccessGrant> grantsByProject) {
        if (grantsByProject.isEmpty()) {
            return Map.of();
        }
        return userNotificationReadMarkerRepository
                .findAllByCompanyIdAndUserAccountIdAndSharedProjectIdIn(companyContext.requireCompanyId(), actingUserAccountId, grantsByProject.keySet()).stream()
                .collect(Collectors.toMap(UserNotificationReadMarker::getSharedProjectId,
                        UserNotificationReadMarker::getLastReadNotificationId));
    }

    private static int requirePageSize(Integer limit) {
        if (limit == null) {
            return DEFAULT_PAGE_SIZE;
        }
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be between 1 and " + MAX_PAGE_SIZE);
        }
        return limit;
    }
}
