package com.securedev.backend.project;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.githubapp.GithubInstallationStatus;
import com.securedev.backend.githubapp.GithubInstallationRepository;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.project.dto.ConnectSharedProjectRequest;
import com.securedev.backend.project.dto.SharedProjectResponse;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

@Service
public class SharedProjectServiceImpl implements SharedProjectService {

    static final String REPOSITORY_NOT_CONNECTABLE =
            "Install the SecureDev GitHub App on this repository and connect it to your company first";

    /** GitHub rules: owner = letters/digits/hyphen (max 39); repo = letters/digits/. _ - (max 100). */
    private static final Pattern GITHUB_REPO_OWNER_PATTERN = Pattern.compile("^[A-Za-z0-9-]{1,39}$");
    private static final Pattern GITHUB_REPO_NAME_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,100}$");
    static final String DEFAULT_BRANCH_UNREADABLE_MESSAGE = "Could not read the repository's default branch from GitHub";

    private final SharedProjectRepository sharedProjectRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final UserAccountService userAccountService;
    private final GithubAppClient githubAppClient;
    private final GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;
    private final AuditService auditService;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final CompanyContext companyContext;
    private final GithubInstallationRepository githubInstallationRepository;
    private final PermissionService permissionService;

    public SharedProjectServiceImpl(SharedProjectRepository sharedProjectRepository,
                                    ProjectMemberRepository projectMemberRepository,
                                    UserAccountService userAccountService,
                                    GithubAppClient githubAppClient,
                                    GithubAppInstallationTokenProvider githubAppInstallationTokenProvider,
                                    AuditService auditService,
                                    ApplicationEventPublisher applicationEventPublisher,
                                    CompanyContext companyContext,
                                    GithubInstallationRepository githubInstallationRepository,
                                    PermissionService permissionService) {
        this.permissionService = permissionService;
        this.githubInstallationRepository = githubInstallationRepository;
        this.companyContext = companyContext;
        this.sharedProjectRepository = sharedProjectRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.userAccountService = userAccountService;
        this.githubAppClient = githubAppClient;
        this.githubAppInstallationTokenProvider = githubAppInstallationTokenProvider;
        this.auditService = auditService;
        this.applicationEventPublisher = applicationEventPublisher;
    }

    @Override
    @Transactional
    public SharedProjectResponse connectSharedProject(Long actingUserAccountId,
                                                      ConnectSharedProjectRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        String githubRepoOwner = requireMatching(request.githubRepoOwner(), GITHUB_REPO_OWNER_PATTERN, "githubRepoOwner");
        String githubRepoName = requireMatching(request.githubRepoName(), GITHUB_REPO_NAME_PATTERN, "githubRepoName");
        // request.defaultBranchName() is ignored: the default branch always comes from GitHub (below).

        // A project disabled by GitHub (App removed) may be reconnected by its own owner; anything else is taken.
        Optional<SharedProject> existingSharedProject = sharedProjectRepository
                .findByCompanyIdAndGithubRepoOwnerIgnoreCaseAndGithubRepoNameIgnoreCase(companyContext.requireCompanyId(),
                        githubRepoOwner, githubRepoName);
        if (existingSharedProject.isPresent()
                && !isReconnectableByOwner(existingSharedProject.get(), actingUserAccountId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This repository is already connected");
        }

        UserAccount ownerUserAccount = userAccountService.getUserAccountById(companyContext.requireCompanyId(), actingUserAccountId);
        // Feature O3: turning a repository into a project needs projects.create.
        if (!permissionService.has(ownerUserAccount, Permission.PROJECTS_CREATE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role does not allow connecting repositories");
        }

        // 1. The SecureDev GitHub App must be installed on this repo, by an installation linked to this company
        //    (Feature O4: another company's installation is never used). O5-B2: one answer for both, so it never
        //    tells whether another company connected the repository.
        Long githubAppInstallationId = githubAppClient
                .findRepositoryInstallationId(githubRepoOwner, githubRepoName)
                .flatMap(installationId -> githubInstallationRepository.findByCompanyIdAndGithubInstallationId(
                        companyContext.requireCompanyId(), installationId))
                .filter(installation -> installation.getInstallationStatus() == GithubInstallationStatus.ACTIVE)
                .map(installation -> installation.getGithubInstallationId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, REPOSITORY_NOT_CONNECTABLE));

        // 2. Only a GitHub admin of the repo may connect it.
        String repositoryAccessToken = githubAppInstallationTokenProvider
                .getRepositoryAccessToken(githubAppInstallationId, githubRepoName);
        String callerRepositoryPermission = githubAppClient.getUserRepositoryPermission(
                githubRepoOwner, githubRepoName, ownerUserAccount.getGithubLogin(), repositoryAccessToken);
        if (!"admin".equals(callerRepositoryPermission)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only a GitHub admin of this repository can connect it");
        }

        String defaultBranchName = readGithubDefaultBranch(githubRepoOwner, githubRepoName, repositoryAccessToken);

        if (existingSharedProject.isPresent()) {
            updateDefaultBranch(existingSharedProject.get(), defaultBranchName, actingUserAccountId);
            SharedProjectResponse reactivatedProject =
                    reactivateSharedProject(existingSharedProject.get(), githubAppInstallationId, actingUserAccountId);
            publishProjectConnected(existingSharedProject.get());
            return reactivatedProject;
        }

        SharedProject newSharedProject =
                new SharedProject(githubRepoOwner, githubRepoName, defaultBranchName, ownerUserAccount);
        newSharedProject.setGithubAppInstallationId(githubAppInstallationId);
        SharedProject savedSharedProject = sharedProjectRepository.save(newSharedProject);

        // The owner is also a member (OWNER, whole project) → one table answers every access question.
        ProjectMember ownerProjectMember = projectMemberRepository.save(
                new ProjectMember(savedSharedProject, ownerUserAccount,
                        ProjectMemberRole.OWNER, null, ownerUserAccount));

        publishProjectConnected(savedSharedProject);
        return toSharedProjectResponse(ownerProjectMember);
    }

    @Override
    @Transactional
    public SharedProjectResponse connectFromCompanyInstallation(Long actingUserAccountId, Long githubAppInstallationId,
                                                                String githubRepoOwner, String githubRepoName,
                                                                String defaultBranchName) {
        String owner = requireMatching(githubRepoOwner, GITHUB_REPO_OWNER_PATTERN, "githubRepoOwner");
        String name = requireMatching(githubRepoName, GITHUB_REPO_NAME_PATTERN, "githubRepoName");
        String branch = DefaultBranchNames.isValid(defaultBranchName) ? defaultBranchName : "main";
        Long companyId = companyContext.requireCompanyId();
        Optional<SharedProject> existingSharedProject = sharedProjectRepository
                .findByCompanyIdAndGithubRepoOwnerIgnoreCaseAndGithubRepoNameIgnoreCase(companyId, owner, name);
        if (existingSharedProject.isPresent() && existingSharedProject.get().isActive()) {
            return projectMemberRepository.findMembership(companyId, existingSharedProject.get().getSharedProjectId(),
                    actingUserAccountId).map(this::toSharedProjectResponse)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                            "This repository is already connected"));
        }
        if (existingSharedProject.isPresent()) {
            updateDefaultBranch(existingSharedProject.get(), branch, actingUserAccountId);
            SharedProjectResponse reactivatedProject =
                    reactivateSharedProject(existingSharedProject.get(), githubAppInstallationId, actingUserAccountId);
            publishProjectConnected(existingSharedProject.get());
            return reactivatedProject;
        }
        UserAccount ownerUserAccount = userAccountService.getUserAccountById(companyId, actingUserAccountId);
        SharedProject newSharedProject = new SharedProject(owner, name, branch, ownerUserAccount);
        newSharedProject.setGithubAppInstallationId(githubAppInstallationId);
        SharedProject savedSharedProject = sharedProjectRepository.save(newSharedProject);
        ProjectMember ownerProjectMember = projectMemberRepository.save(new ProjectMember(savedSharedProject,
                ownerUserAccount, ProjectMemberRole.OWNER, null, ownerUserAccount));
        auditService.recordAuditEvent(AuditEventType.PROJECT_CONNECTED, actingUserAccountId,
                savedSharedProject.getSharedProjectId(), savedSharedProject.getGithubRepoFullName());
        publishProjectConnected(savedSharedProject);
        return toSharedProjectResponse(ownerProjectMember);
    }

    /** E.g. the toolchain module reads the repo's tool versions (after the commit, in the background). */
    private void publishProjectConnected(SharedProject sharedProject) {
        applicationEventPublisher.publishEvent(new SharedProjectConnectedEvent(sharedProject.getSharedProjectId(),
                sharedProject.getGithubRepoFullName(), sharedProject.getGithubRepoName(),
                sharedProject.getGithubAppInstallationId(), sharedProject.getDefaultBranchName()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<SharedProjectResponse> listMySharedProjects(Long actingUserAccountId) {
        return projectMemberRepository.findAllMembershipsOfUser(companyContext.requireCompanyId(), actingUserAccountId)
                .stream()
                .map(this::toSharedProjectResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public SharedProjectResponse getSharedProjectForMember(Long actingUserAccountId, Long sharedProjectId) {
        return projectMemberRepository.findMembership(companyContext.requireCompanyId(), sharedProjectId, actingUserAccountId)
                .map(this::toSharedProjectResponse)
                // Same 404 whether the project is missing or the user isn't a member.
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
    }

    /** GitHub's default branch, with the App token already used for the admin check. 502 if unreadable. */
    private String readGithubDefaultBranch(String githubRepoOwner, String githubRepoName, String repositoryAccessToken) {
        String githubDefaultBranchName;
        try {
            githubDefaultBranchName = githubAppClient.getRepositoryDefaultBranch(
                    githubRepoOwner, githubRepoName, repositoryAccessToken);
        } catch (RestClientException githubFailure) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, DEFAULT_BRANCH_UNREADABLE_MESSAGE);
        }
        if (!DefaultBranchNames.isValid(githubDefaultBranchName)) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, DEFAULT_BRANCH_UNREADABLE_MESSAGE);
        }
        return githubDefaultBranchName;
    }

    /** Reconnect: the default branch may have changed on GitHub meanwhile. */
    private void updateDefaultBranch(SharedProject sharedProject, String githubDefaultBranchName, Long actingUserAccountId) {
        String previousDefaultBranchName = sharedProject.getDefaultBranchName();
        if (!githubDefaultBranchName.equals(previousDefaultBranchName)) {
            sharedProject.setDefaultBranchName(githubDefaultBranchName);
            auditService.recordAuditEvent(AuditEventType.PROJECT_DEFAULT_BRANCH_CHANGED, actingUserAccountId,
                    sharedProject.getSharedProjectId(), sharedProject.getGithubRepoFullName() + ": "
                            + previousDefaultBranchName + " -> " + githubDefaultBranchName);
        }
    }

    private static boolean isReconnectableByOwner(SharedProject sharedProject, Long actingUserAccountId) {
        return !sharedProject.isActive()
                && sharedProject.getOwnerUserAccount().getUserAccountId().equals(actingUserAccountId);
    }

    /**
     * Same row, members, branches and default branch (existing workspaces are based on it); only the
     * (possibly new) App installation and the status change. The admin/App checks above already passed.
     */
    private SharedProjectResponse reactivateSharedProject(SharedProject sharedProject, Long githubAppInstallationId,
                                                          Long actingUserAccountId) {
        SharedProjectStatus previousStatus = sharedProject.getSharedProjectStatus();
        sharedProject.setGithubAppInstallationId(githubAppInstallationId);
        sharedProject.setSharedProjectStatus(SharedProjectStatus.ACTIVE);
        auditService.recordAuditEvent(AuditEventType.PROJECT_ENABLED, actingUserAccountId,
                sharedProject.getSharedProjectId(),
                sharedProject.getGithubRepoFullName() + ": ACTIVE (owner reconnected, was " + previousStatus + ")");
        ProjectMember ownerProjectMember = projectMemberRepository
                .findMembership(companyContext.requireCompanyId(), sharedProject.getSharedProjectId(), actingUserAccountId)
                .orElseThrow(() -> new IllegalStateException("Project owner has no OWNER membership"));
        return toSharedProjectResponse(ownerProjectMember);
    }

    private SharedProjectResponse toSharedProjectResponse(ProjectMember projectMember) {
        SharedProject sharedProject = projectMember.getSharedProject();
        return new SharedProjectResponse(
                sharedProject.getSharedProjectId(),
                sharedProject.getGithubRepoFullName(),
                sharedProject.getDefaultBranchName(),
                projectMember.getProjectMemberRole(),
                projectMember.getSharedFolderPath(),
                sharedProject.getSharedProjectStatus()
        );
    }

    private static String requireMatching(String value, Pattern pattern, String fieldName) {
        String trimmedValue = (value == null) ? "" : value.trim();
        if (!pattern.matcher(trimmedValue).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid " + fieldName);
        }
        return trimmedValue;
    }
}