package com.securedev.backend.home;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.alert.AlertService;
import com.securedev.backend.audit.AuditEvent;
import com.securedev.backend.audit.AuditEventRepository;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.githubapp.GithubInstallationRepository;
import com.securedev.backend.githubapp.GithubInstallationStatus;
import com.securedev.backend.home.HomeResponses.ActivityResponse;
import com.securedev.backend.home.HomeResponses.AdminSummaryResponse;
import com.securedev.backend.home.HomeResponses.HomeProjectResponse;
import com.securedev.backend.home.HomeResponses.HomeResponse;
import com.securedev.backend.home.HomeResponses.ProjectOverviewResponse;
import com.securedev.backend.home.HomeResponses.ResumeResponse;
import com.securedev.backend.invite.InviteRepository;
import com.securedev.backend.invite.InviteStatus;
import com.securedev.backend.notification.UserNotificationFeedService;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectAccessPolicy;
import com.securedev.backend.project.ProjectMemberRepository;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.terminal.WorkspaceContainer;
import com.securedev.backend.terminal.WorkspaceContainerRepository;
import com.securedev.backend.terminal.WorkspaceContainerState;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.testgate.WorkspaceTestRunService;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import com.securedev.backend.user.UserAccountStatus;
import com.securedev.backend.workspace.Workspace;
import com.securedev.backend.workspace.WorkspaceRepository;
import com.securedev.backend.workspace.WorkspaceStatus;
import com.securedev.backend.workspace.WorkspaceSyncService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class HomeServiceImpl implements HomeService {

    private static final Logger LOGGER = LoggerFactory.getLogger(HomeServiceImpl.class);
    static final Set<AuditEventType> ACTIVITY_TYPES = EnumSet.of(AuditEventType.WORKSPACE_OPENED,
            AuditEventType.COMMIT_CREATED, AuditEventType.BRANCH_PUSHED, AuditEventType.PULL_REQUEST_OPENED,
            AuditEventType.WORKSPACE_SETUP_RERUN_REQUESTED, AuditEventType.TEST_RUN_PASSED, AuditEventType.TEST_RUN_FAILED);
    static final int ACTIVITY_ROWS = 10;
    static final int ACTIVITY_PAGE = 10;
    static final int MAX_ACTIVITY_PAGE = 50;
    static final int UPDATE_ROWS = 10;
    /** Commits behind is a local git read per workspace; Home asks for at most this many. */
    static final int MAX_SYNC_CHECKS = 10;

    private final CurrentUserProvider currentUserProvider;
    private final PermissionService permissionService;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final SharedProjectRepository sharedProjectRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final WorkspaceRepository workspaceRepository;
    private final WorkspaceContainerRepository workspaceContainerRepository;
    private final WorkspaceSyncService workspaceSyncService;
    private final WorkspaceTestRunService workspaceTestRunService;
    private final UserNotificationFeedService userNotificationFeedService;
    private final AlertService alertService;
    private final AuditEventRepository auditEventRepository;
    private final UserAccountRepository userAccountRepository;
    private final InviteRepository inviteRepository;
    private final GithubInstallationRepository githubInstallationRepository;
    private final Clock clock;

    public HomeServiceImpl(CurrentUserProvider currentUserProvider, PermissionService permissionService,
                           ProjectAccessPolicy projectAccessPolicy, SharedProjectRepository sharedProjectRepository,
                           ProjectMemberRepository projectMemberRepository, WorkspaceRepository workspaceRepository,
                           WorkspaceContainerRepository workspaceContainerRepository,
                           WorkspaceSyncService workspaceSyncService,
                           WorkspaceTestRunService workspaceTestRunService,
                           UserNotificationFeedService userNotificationFeedService, AlertService alertService,
                           AuditEventRepository auditEventRepository, UserAccountRepository userAccountRepository,
                           InviteRepository inviteRepository, GithubInstallationRepository githubInstallationRepository) {
        this.currentUserProvider = currentUserProvider;
        this.permissionService = permissionService;
        this.projectAccessPolicy = projectAccessPolicy;
        this.sharedProjectRepository = sharedProjectRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.workspaceRepository = workspaceRepository;
        this.workspaceContainerRepository = workspaceContainerRepository;
        this.workspaceSyncService = workspaceSyncService;
        this.workspaceTestRunService = workspaceTestRunService;
        this.userNotificationFeedService = userNotificationFeedService;
        this.alertService = alertService;
        this.auditEventRepository = auditEventRepository;
        this.userAccountRepository = userAccountRepository;
        this.inviteRepository = inviteRepository;
        this.githubInstallationRepository = githubInstallationRepository;
        this.clock = Clock.systemUTC();
    }

    @Override
    public HomeResponses.ActivityPageResponse activityPage(String scope, String cursor, Integer size) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        Long companyId = me.getCompanyId();
        boolean team = "TEAM".equalsIgnoreCase(scope);
        if (!team && !"MINE".equalsIgnoreCase(scope)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid scope");
        }
        int pageSize = size == null ? ACTIVITY_PAGE : Math.max(1, Math.min(size, MAX_ACTIVITY_PAGE));
        Long before = parseCursor(cursor);
        boolean managesAllProjects = permissionService.permissionsOf(me).contains(Permission.PROJECTS_MANAGE);
        Map<Long, ProjectAccessGrant> grants = projectAccessPolicy.listProjectAccessGrantsOfUser(me.getUserAccountId())
                .stream().collect(Collectors.toMap(ProjectAccessGrant::sharedProjectId, Function.identity(), (a, b) -> a));
        List<SharedProject> visibleProjects = sharedProjectRepository
                .findAllByCompanyIdOrderByGithubRepoOwnerAscGithubRepoNameAsc(companyId).stream()
                .filter(project -> managesAllProjects || grants.containsKey(project.getSharedProjectId()))
                .toList();
        Map<Long, String> projectNames = visibleProjects.stream()
                .collect(Collectors.toMap(SharedProject::getSharedProjectId, SharedProject::getGithubRepoFullName));
        List<AuditEvent> rows;
        if (team) {
            List<Long> auditable = auditableProjects(me.getUserAccountId(), visibleProjects);
            rows = auditable.isEmpty() ? List.of() : auditEventRepository.findTeamActivityPage(companyId, auditable,
                    ACTIVITY_TYPES, before, PageRequest.of(0, pageSize + 1));
        } else {
            rows = auditEventRepository.findMyActivityPage(companyId, me.getUserAccountId(), ACTIVITY_TYPES, before,
                    PageRequest.of(0, pageSize + 1));
        }
        boolean more = rows.size() > pageSize;
        List<AuditEvent> page = more ? rows.subList(0, pageSize) : rows;
        Map<Long, String> names = new HashMap<>();
        List<ActivityResponse> items = page.stream()
                .filter(event -> event.getSharedProjectId() == null || projectNames.containsKey(event.getSharedProjectId()))
                .map(event -> toActivity(event, projectNames, !team ? null : names.computeIfAbsent(
                        event.getActorUserAccountId() == null ? -1L : event.getActorUserAccountId(),
                        actor -> nameOf(companyId, actor))))
                .toList();
        // The cursor is the last row read, even when a row was hidden: no row is ever skipped or repeated.
        return new HomeResponses.ActivityPageResponse(items, more ? String.valueOf(page.getLast().getAuditEventId()) : null);
    }

    private static Long parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        if (!cursor.matches("^[1-9][0-9]{0,17}$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cursor");
        }
        return Long.valueOf(cursor);
    }

    private List<Long> auditableProjects(Long userAccountId, List<SharedProject> visibleProjects) {
        return visibleProjects.stream().map(SharedProject::getSharedProjectId)
                .filter(projectId -> permissionService.hasProjectPermission(userAccountId, projectId, Permission.AUDIT_VIEW))
                .toList();
    }

    @Override
    public HomeResponse getHome() {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        Long companyId = me.getCompanyId();
        Set<Permission> permissions = permissionService.permissionsOf(me);
        boolean managesAllProjects = permissions.contains(Permission.PROJECTS_MANAGE);

        Map<Long, ProjectAccessGrant> grants = projectAccessPolicy.listProjectAccessGrantsOfUser(me.getUserAccountId())
                .stream().collect(Collectors.toMap(ProjectAccessGrant::sharedProjectId, Function.identity(), (a, b) -> a));
        List<SharedProject> visibleProjects = sharedProjectRepository
                .findAllByCompanyIdOrderByGithubRepoOwnerAscGithubRepoNameAsc(companyId).stream()
                .filter(project -> managesAllProjects || grants.containsKey(project.getSharedProjectId()))
                .toList();
        Map<Long, String> projectNames = visibleProjects.stream()
                .collect(Collectors.toMap(SharedProject::getSharedProjectId, SharedProject::getGithubRepoFullName));

        Map<Long, Workspace> myWorkspaces = workspacesOf(me);
        Map<Long, Long> unreadByProject = userNotificationFeedService.getUnreadCountsByProject(me.getUserAccountId());

        List<HomeProjectResponse> projects = new ArrayList<>();
        int syncChecks = 0;
        for (SharedProject project : visibleProjects) {
            Workspace workspace = myWorkspaces.get(project.getSharedProjectId());
            boolean checkSync = workspace != null && workspace.getStatus() == WorkspaceStatus.READY && syncChecks++ < MAX_SYNC_CHECKS;
            projects.add(projectRowOf(me, project, grants.get(project.getSharedProjectId()), workspace, unreadByProject, checkSync));
        }

        boolean seesTeam = visibleProjects.stream().anyMatch(project ->
                permissionService.hasProjectPermission(me.getUserAccountId(), project.getSharedProjectId(), Permission.AUDIT_VIEW));
        return new HomeResponse(
                resumeOf(companyId, myWorkspaces, grants, projectNames),
                projects,
                userNotificationFeedService.getNotificationFeed(me.getUserAccountId(), null, UPDATE_ROWS).items(),
                unreadByProject.values().stream().mapToLong(Long::longValue).sum(),
                alertService.unreadCountMine().unreadCount(),
                myActivity(companyId, me.getUserAccountId(), projectNames),
                seesTeam ? teamActivity(companyId, me.getUserAccountId(), visibleProjects, projectNames) : null,
                permissions.contains(Permission.MEMBERS_MANAGE) ? adminSummary(companyId) : null);
    }

    @Override
    public ProjectOverviewResponse getProjectOverview(Long projectId) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        boolean managesAllProjects = permissionService.permissionsOf(me).contains(Permission.PROJECTS_MANAGE);
        ProjectAccessGrant grant = projectAccessPolicy.listProjectAccessGrantsOfUser(me.getUserAccountId()).stream()
                .filter(candidate -> candidate.sharedProjectId().equals(projectId)).findFirst().orElse(null);
        SharedProject project = sharedProjectRepository.findByCompanyIdAndSharedProjectId(me.getCompanyId(), projectId)
                .filter(found -> grant != null || managesAllProjects)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
        HomeProjectResponse row = projectRowOf(me, project, grant, workspacesOf(me).get(projectId),
                userNotificationFeedService.getUnreadCountsByProject(me.getUserAccountId()), true);
        List<String> projectPermissions = Arrays.stream(Permission.values())
                .filter(permission -> permission.scope() == Permission.Scope.PROJECT)
                .filter(permission -> permissionService.hasProjectPermission(me.getUserAccountId(), projectId, permission))
                .map(Permission::key).sorted().toList();
        return new ProjectOverviewResponse(row, projectPermissions);
    }

    /** One project as Home lists it; the workspace and commits behind only for members. */
    private HomeProjectResponse projectRowOf(UserAccount me, SharedProject project, ProjectAccessGrant grant,
                                             Workspace myWorkspace, Map<Long, Long> unreadByProject, boolean checkSync) {
        Long projectId = project.getSharedProjectId();
        Workspace workspace = grant == null ? null : myWorkspace;
        Integer commitsBehind = workspace != null && workspace.getStatus() == WorkspaceStatus.READY && project.isActive()
                && checkSync ? commitsBehind(me.getUserAccountId(), workspace.getWorkspaceId()) : null;
        boolean canManageAccess = permissionService.hasProjectPermission(me.getUserAccountId(), projectId,
                Permission.PROJECT_MEMBERS_MANAGE);
        return new HomeProjectResponse(projectId, project.getGithubRepoFullName(), project.getDefaultBranchName(),
                project.getSharedProjectStatus().name(), grant != null,
                grant == null ? null : grant.projectMemberRole().name(),
                grant == null ? null : grant.sharedFolderPath(),
                grant != null && !grant.canWriteCode(),
                workspace == null ? null : workspace.getWorkspaceId(), workspaceStatusOf(workspace), commitsBehind,
                workspace == null ? null : workspaceTestRunService.latestRunState(workspace.getWorkspaceId())
                        .map(Enum::name).orElse(null),
                unreadByProject.getOrDefault(projectId, 0L),
                canManageAccess ? (long) projectMemberRepository.findAllMembersOfProject(me.getCompanyId(), projectId).size() : null,
                canManageAccess);
    }

    private Map<Long, Workspace> workspacesOf(UserAccount me) {
        Map<Long, Workspace> myWorkspaces = new HashMap<>();
        for (Workspace workspace : workspaceRepository.findAllOfUser(me.getCompanyId(), me.getUserAccountId())) {
            if (workspace.getStatus() != WorkspaceStatus.DELETED && workspace.getStatus() != WorkspaceStatus.DELETING) {
                myWorkspaces.put(workspace.getSharedProject().getSharedProjectId(), workspace);
            }
        }
        return myWorkspaces;
    }

    private String workspaceStatusOf(Workspace workspace) {
        if (workspace == null) {
            return "NONE";
        }
        return switch (workspace.getStatus()) {
            case CREATING -> "PREPARING";
            case FAILED -> "FAILED";
            case READY -> workspaceContainerRepository.findByCompanyIdAndWorkspaceId(workspace.getCompanyId(),
                            workspace.getWorkspaceId())
                    .map(container -> container.getState() == WorkspaceContainerState.RUNNING ? "RUNNING"
                            : container.getState() == WorkspaceContainerState.STOPPED ? "STOPPED" : "READY")
                    .orElse("READY");
            default -> "NONE";
        };
    }

    private Integer commitsBehind(Long userAccountId, String workspaceId) {
        try {
            return workspaceSyncService.getWorkspaceSyncStatus(userAccountId, workspaceId).commitsBehind();
        } catch (ResponseStatusException | IllegalStateException unknown) {
            LOGGER.debug("Commits behind of {} unknown ({})", workspaceId, unknown.getClass().getSimpleName());
            return null;
        }
    }

    /** The READY workspace used last (container activity, else creation) in a project still open to the member. */
    private ResumeResponse resumeOf(Long companyId, Map<Long, Workspace> myWorkspaces, Map<Long, ProjectAccessGrant> grants,
                                    Map<Long, String> projectNames) {
        return myWorkspaces.values().stream()
                .filter(workspace -> workspace.getStatus() == WorkspaceStatus.READY)
                .filter(workspace -> grants.containsKey(workspace.getSharedProject().getSharedProjectId()))
                .filter(workspace -> workspace.getSharedProject().isActive())
                .map(workspace -> {
                    Optional<WorkspaceContainer> container = workspaceContainerRepository.findByCompanyIdAndWorkspaceId(
                            companyId, workspace.getWorkspaceId());
                    Instant lastActive = container.map(WorkspaceContainer::getLastActivityAt).orElse(workspace.getCreatedAt());
                    Long projectId = workspace.getSharedProject().getSharedProjectId();
                    return new ResumeResponse(workspace.getWorkspaceId(), projectId, projectNames.get(projectId),
                            workspaceStatusOf(workspace), lastActive);
                })
                .max(Comparator.comparing(ResumeResponse::lastActiveAt))
                .orElse(null);
    }

    private List<ActivityResponse> myActivity(Long companyId, Long userAccountId, Map<Long, String> projectNames) {
        return auditEventRepository.findMyActivityPage(companyId, userAccountId, ACTIVITY_TYPES, null,
                        PageRequest.of(0, ACTIVITY_ROWS)).stream()
                .filter(event -> event.getSharedProjectId() == null || projectNames.containsKey(event.getSharedProjectId()))
                .map(event -> toActivity(event, projectNames, null))
                .toList();
    }

    /** audit.view: the team's actions in the projects where the member holds audit.view. */
    private List<ActivityResponse> teamActivity(Long companyId, Long userAccountId, List<SharedProject> visibleProjects,
                                                Map<Long, String> projectNames) {
        List<Long> auditable = auditableProjects(userAccountId, visibleProjects);
        Map<Long, String> names = new HashMap<>();
        if (auditable.isEmpty()) {
            return List.of();
        }
        return auditEventRepository.findTeamActivityPage(companyId, auditable, ACTIVITY_TYPES, null,
                        PageRequest.of(0, ACTIVITY_ROWS)).stream()
                .map(event -> toActivity(event, projectNames, names.computeIfAbsent(
                        event.getActorUserAccountId() == null ? -1L : event.getActorUserAccountId(),
                        actor -> nameOf(companyId, actor))))
                .toList();
    }

    private static ActivityResponse toActivity(AuditEvent event, Map<Long, String> projectNames, String actorName) {
        return new ActivityResponse(event.getAuditEventId(), event.getAuditEventType().name(), event.getSharedProjectId(),
                event.getSharedProjectId() == null ? null : projectNames.get(event.getSharedProjectId()), actorName,
                event.getOccurredAt());
    }

    private String nameOf(Long companyId, Long userAccountId) {
        return userAccountRepository.findByCompanyIdAndUserAccountId(companyId, userAccountId)
                .map(user -> user.getDisplayName() != null ? user.getDisplayName()
                        : user.getGithubLogin() != null ? user.getGithubLogin() : "A teammate")
                .orElse("SecureDev");
    }

    private AdminSummaryResponse adminSummary(Long companyId) {
        Instant now = clock.instant();
        return new AdminSummaryResponse(
                userAccountRepository.countByCompanyIdAndUserStatusNot(companyId, UserAccountStatus.REMOVED),
                inviteRepository.findAllByCompanyIdOrderByCreatedAtDesc(companyId).stream()
                        .filter(invite -> invite.getInviteStatus() == InviteStatus.PENDING && invite.isUsableAt(now)).count(),
                githubInstallationRepository.existsByCompanyIdAndInstallationStatus(companyId, GithubInstallationStatus.ACTIVE),
                sharedProjectRepository.countByCompanyId(companyId));
    }
}
