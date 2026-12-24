package com.securedev.backend.workspace;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditedPaths;
import com.securedev.backend.terminal.WorkspaceWorkTreeGuard;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.git.BranchNamePolicy;
import com.securedev.backend.git.GitAuthenticationFailedException;
import com.securedev.backend.git.GitChangedFile;
import com.securedev.backend.git.GitCommitAuthor;
import com.securedev.backend.git.GitDiffOutput;
import com.securedev.backend.git.GitPushRejectedException;
import com.securedev.backend.git.WorkspaceBranch;
import com.securedev.backend.git.WorkspaceBranchRepository;
import com.securedev.backend.git.WorkspaceGitLocation;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.githubapp.dto.GithubPullRequestResponse;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.testgate.TestGate;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.workspace.dto.ChangedFileResponse;
import com.securedev.backend.workspace.dto.CommitRequest;
import com.securedev.backend.workspace.dto.CommitResponse;
import com.securedev.backend.workspace.dto.CreateBranchRequest;
import com.securedev.backend.workspace.dto.CreateBranchResponse;
import com.securedev.backend.workspace.dto.CreatePullRequestRequest;
import com.securedev.backend.workspace.dto.CreatePullRequestResponse;
import com.securedev.backend.workspace.dto.DiscardChangesRequest;
import com.securedev.backend.workspace.dto.DiscardChangesResponse;
import com.securedev.backend.workspace.dto.PushBranchRequest;
import com.securedev.backend.workspace.dto.PushResponse;
import com.securedev.backend.workspace.dto.WorkspaceDiffResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

@Service
public class WorkspaceChangeServiceImpl implements WorkspaceChangeService {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceChangeServiceImpl.class);

    private static final int MAX_COMMIT_MESSAGE_LENGTH = 500;
    private static final int MAX_PULL_REQUEST_TITLE_LENGTH = 256;
    private static final int MAX_PULL_REQUEST_BODY_LENGTH = 10_000;
    private static final String GIT_DIRECTORY_NAME = ".git";
    static final String BUILD_FILES_READ_ONLY_MESSAGE =
            "Build files are read-only for folder members; commit your other files by path";

    private final WorkspaceService workspaceService;
    private final WorkspaceRepository workspaceRepository;
    private final UserAccountService userAccountService;
    private final BranchNamePolicy branchNamePolicy;
    private final WorkspaceBranchRepository workspaceBranchRepository;
    private final WorkspaceGitService workspaceGitService;
    private final GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;
    private final GithubAppClient githubAppClient;
    private final AuditService auditService;
    private final WorkspaceStorageLocator workspaceStorageLocator;
    /** One lock per workspace (shared with the build-files sync): never two git runs in one folder (index.lock). */
    private final WorkspaceGitLocks workspaceGitLocks;
    /** Feature C2 (G3): git touching the work tree runs while the workspace container is paused. */
    private final WorkspaceWorkTreeGuard workspaceWorkTreeGuard;
    private final CompanyContext companyContext;
    /** Feature T: push and pull request need passing tests on the commit. */
    private final TestGate testGate;

    public WorkspaceChangeServiceImpl(WorkspaceService workspaceService,
                                      WorkspaceRepository workspaceRepository,
                                      UserAccountService userAccountService,
                                      BranchNamePolicy branchNamePolicy,
                                      WorkspaceBranchRepository workspaceBranchRepository,
                                      WorkspaceGitService workspaceGitService,
                                      GithubAppInstallationTokenProvider githubAppInstallationTokenProvider,
                                      GithubAppClient githubAppClient,
                                      AuditService auditService,
                                      WorkspaceStorageLocator workspaceStorageLocator,
                                      WorkspaceGitLocks workspaceGitLocks,
                                      WorkspaceWorkTreeGuard workspaceWorkTreeGuard,
                                      CompanyContext companyContext,
                                      TestGate testGate) {
        this.companyContext = companyContext;
        this.testGate = testGate;
        this.workspaceService = workspaceService;
        this.workspaceRepository = workspaceRepository;
        this.userAccountService = userAccountService;
        this.branchNamePolicy = branchNamePolicy;
        this.workspaceBranchRepository = workspaceBranchRepository;
        this.workspaceGitService = workspaceGitService;
        this.githubAppInstallationTokenProvider = githubAppInstallationTokenProvider;
        this.githubAppClient = githubAppClient;
        this.auditService = auditService;
        this.workspaceStorageLocator = workspaceStorageLocator;
        this.workspaceGitLocks = workspaceGitLocks;
        this.workspaceWorkTreeGuard = workspaceWorkTreeGuard;
    }

    @Override
    public CreateBranchResponse createBranch(Long actingUserAccountId, String workspaceId,
                                             CreateBranchRequest createBranchRequest) {
        WorkspaceChangeContext workspaceChangeContext = requireCommittingChangeContext(actingUserAccountId, workspaceId);
        String branchName;
        try {
            branchName = branchNamePolicy.buildMemberBranchName(
                    workspaceChangeContext.actingUserAccount().getGithubLogin(),
                    createBranchRequest == null ? null : createBranchRequest.name());
        } catch (IllegalArgumentException invalidBranchName) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, invalidBranchName.getMessage());
        }
        Long sharedProjectId = workspaceChangeContext.projectCoordinates().sharedProjectId();
        if (workspaceBranchRepository.existsByCompanyIdAndSharedProjectIdAndBranchName(companyContext.requireCompanyId(), sharedProjectId, branchName)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A branch with this name already exists");
        }
        String baseBranchName = workspaceChangeContext.projectCoordinates().defaultBranchName();

        withWorkspaceGitLock(workspaceId, () -> runGitStep(
                () -> workspaceWorkTreeGuard.whileContainerPaused(workspaceId, List.of(), () -> {
                    workspaceGitService.createBranch(workspaceChangeContext.workspaceGitLocation(),
                            branchName, baseBranchName);
                    return null;
                }),
                HttpStatus.CONFLICT, "Could not create the branch (conflicting local changes?)", workspaceId));
        try {
            workspaceBranchRepository.save(new WorkspaceBranch(companyContext.requireCompanyId(), 
                    workspaceId, sharedProjectId, branchName, actingUserAccountId, baseBranchName));
        } catch (DataIntegrityViolationException branchNameTaken) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A branch with this name already exists");
        }
        auditService.recordAuditEvent(AuditEventType.BRANCH_CREATED, actingUserAccountId, sharedProjectId,
                branchName + " (from " + baseBranchName + ")");
        return new CreateBranchResponse(branchName, baseBranchName);
    }

    @Override
    public List<ChangedFileResponse> listChangedFiles(Long actingUserAccountId, String workspaceId) {
        WorkspaceChangeContext workspaceChangeContext = requireWorkspaceChangeContext(actingUserAccountId, workspaceId);
        List<GitChangedFile> changedFiles = listChangedFilesInScope(workspaceChangeContext);
        return changedFiles.stream()
                .map(changedFile -> new ChangedFileResponse(
                        changedFile.path(), changedFile.previousPath(), changedFile.changeType().name()))
                .toList();
    }

    @Override
    public WorkspaceDiffResponse diff(Long actingUserAccountId, String workspaceId, String relativePath) {
        WorkspaceChangeContext workspaceChangeContext = requireWorkspaceChangeContext(actingUserAccountId, workspaceId);
        listChangedFilesInScope(workspaceChangeContext); // 403 if any change is outside the shared folder
        List<String> diffPaths = List.of();
        String normalizedRelativePath = null;
        if (relativePath != null && !relativePath.isBlank()) {
            normalizedRelativePath = normalizeRequestedPath(relativePath);
            requirePathInScope(workspaceChangeContext, normalizedRelativePath);
            diffPaths = List.of(normalizedRelativePath);
        }
        List<String> finalDiffPaths = diffPaths;
        GitDiffOutput gitDiffOutput = runGitStep(
                () -> workspaceWorkTreeGuard.whileContainerPaused(workspaceId, finalDiffPaths,
                        () -> workspaceGitService.diff(workspaceChangeContext.workspaceGitLocation(), finalDiffPaths)),
                HttpStatus.CONFLICT, "Could not compute the diff", workspaceId);
        return new WorkspaceDiffResponse(normalizedRelativePath, gitDiffOutput.diffText(), gitDiffOutput.truncated());
    }

    @Override
    public DiscardChangesResponse discardChanges(Long actingUserAccountId, String workspaceId,
                                                 DiscardChangesRequest discardChangesRequest) {
        List<String> requestedPaths = discardChangesRequest.paths().stream()
                .map(WorkspaceChangeServiceImpl::normalizeRequestedPath)
                .distinct()
                .toList();
        WorkspaceChangeContext workspaceChangeContext = requireWritableChangeContext(actingUserAccountId, workspaceId);

        return withWorkspaceGitLock(workspaceId, () -> {
            List<GitChangedFile> changedFiles = listChangedFilesInScope(workspaceChangeContext);
            Set<GitChangedFile> discardedFiles = new LinkedHashSet<>();
            for (String requestedPath : requestedPaths) {
                // The shared folder or a read-only build file; 403 (audited) for anything else.
                requirePathInScope(workspaceChangeContext, requestedPath);
                List<GitChangedFile> matchingFiles = changedFiles.stream()
                        .filter(changedFile -> isSameOrInside(changedFile.path(), requestedPath)
                                || (changedFile.previousPath() != null
                                && isSameOrInside(changedFile.previousPath(), requestedPath)))
                        .toList();
                if (matchingFiles.isEmpty()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No changes in path: " + requestedPath);
                }
                discardedFiles.addAll(matchingFiles);
            }
            Set<String> discardPaths = new LinkedHashSet<>();
            for (GitChangedFile discardedFile : discardedFiles) {
                discardPaths.add(discardedFile.path());
                if (discardedFile.previousPath() != null) {
                    discardPaths.add(discardedFile.previousPath());
                }
            }
            runGitStep(() -> workspaceWorkTreeGuard.whileContainerPaused(workspaceId, discardPaths, () -> {
                workspaceGitService.discardChanges(workspaceChangeContext.workspaceGitLocation(),
                        new ArrayList<>(discardPaths));
                return null;
            }), HttpStatus.CONFLICT, "Could not discard the changes", workspaceId);
            auditService.recordAuditEvent(AuditEventType.WORKSPACE_CHANGES_DISCARDED, actingUserAccountId,
                    workspaceChangeContext.projectCoordinates().sharedProjectId(),
                    workspaceId + ": " + discardedFiles.size() + " files");
            int remainingChangeCount = runGitStep(
                    () -> workspaceWorkTreeGuard.whileContainerPaused(workspaceId, List.of(), () ->
                            workspaceGitService.listChangedFiles(workspaceChangeContext.workspaceGitLocation()).size()),
                    HttpStatus.CONFLICT, "Could not read the workspace changes", workspaceId);
            return new DiscardChangesResponse(discardedFiles.size(), remainingChangeCount);
        });
    }

    @Override
    public CommitResponse commit(Long actingUserAccountId, String workspaceId, CommitRequest commitRequest) {
        String commitMessage = requireCommitMessage(commitRequest);
        WorkspaceChangeContext workspaceChangeContext = requireCommittingChangeContext(actingUserAccountId, workspaceId);
        WorkspaceGitLocation workspaceGitLocation = workspaceChangeContext.workspaceGitLocation();

        return withWorkspaceGitLock(workspaceId, () -> {
            String currentBranchName = requireCurrentBranchName(workspaceChangeContext);
            requireOwnBranch(workspaceChangeContext, currentBranchName);
            List<GitChangedFile> changedFiles = listChangedFilesInScope(workspaceChangeContext);
            List<String> commitPaths = selectCommitPaths(workspaceChangeContext, changedFiles, commitRequest.paths());
            if (commitPaths.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "No changes to commit");
            }
            GitCommitAuthor commitAuthor = GithubCommitIdentity.requireOf(workspaceChangeContext.actingUserAccount());
            String commitSha = runGitStep(
                    () -> workspaceWorkTreeGuard.whileContainerPaused(workspaceId, commitPaths, () ->
                            workspaceGitService.commit(workspaceGitLocation, commitMessage, commitPaths, commitAuthor)),
                    HttpStatus.CONFLICT, "Could not create the commit", workspaceId);
            auditService.recordAuditEvent(AuditEventType.COMMIT_CREATED, actingUserAccountId,
                    workspaceChangeContext.projectCoordinates().sharedProjectId(),
                    currentBranchName + " @ " + commitSha);
            return new CommitResponse(commitSha, currentBranchName);
        });
    }

    @Override
    public PushResponse push(Long actingUserAccountId, String workspaceId, PushBranchRequest pushBranchRequest) {
        WorkspaceChangeContext workspaceChangeContext = requireCommittingChangeContext(actingUserAccountId, workspaceId);
        WorkspaceProjectCoordinates projectCoordinates = workspaceChangeContext.projectCoordinates();
        WorkspaceGitLocation workspaceGitLocation = workspaceChangeContext.workspaceGitLocation();

        return withWorkspaceGitLock(workspaceId, () -> {
            String branchName = requireValidBranchNameOrCurrent(workspaceChangeContext,
                    pushBranchRequest == null ? null : pushBranchRequest.branchName());
            requireOwnBranch(workspaceChangeContext, branchName);
            requireLocalBranch(workspaceChangeContext, branchName);
            String commitSha = runGitStep(() -> workspaceGitService.getBranchHeadSha(workspaceGitLocation, branchName),
                    HttpStatus.CONFLICT, "Could not read the branch", workspaceId);
            testGate.requireReleasable(actingUserAccountId, workspaceId, projectCoordinates.sharedProjectId(), "push",
                    branchName, commitSha, pushBranchRequest == null ? null : pushBranchRequest.bypassReason());

            String repositoryAccessToken = requireRepositoryAccessToken(projectCoordinates);
            try {
                workspaceGitService.push(workspaceGitLocation, projectCoordinates.githubRepoFullName(),
                        branchName, repositoryAccessToken);
            } catch (GitPushRejectedException pushRejected) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "GitHub rejected the push: the branch changed on GitHub (SecureDev never force-pushes)");
            } catch (GitAuthenticationFailedException tokenRejected) {
                LOGGER.warn("Push failed in workspace {}: {}", workspaceId, tokenRejected.getMessage());
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, GitAuthenticationFailedException.SAFE_MESSAGE);
            } catch (IllegalStateException gitPushFailure) {
                LOGGER.warn("Push failed in workspace {}: {}", workspaceId, gitPushFailure.getMessage());
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not push to GitHub");
            }
            String pushedCommitSha = runGitStep(
                    () -> workspaceGitService.getBranchHeadSha(workspaceGitLocation, branchName),
                    HttpStatus.CONFLICT, "Could not read the pushed commit", workspaceId);
            auditService.recordAuditEvent(AuditEventType.BRANCH_PUSHED, actingUserAccountId,
                    projectCoordinates.sharedProjectId(), branchName + " @ " + pushedCommitSha);
            return new PushResponse(branchName, pushedCommitSha);
        });
    }

    @Override
    public CreatePullRequestResponse createPullRequest(Long actingUserAccountId, String workspaceId,
                                                       CreatePullRequestRequest createPullRequestRequest) {
        if (createPullRequestRequest == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        String pullRequestTitle = requireLength(createPullRequestRequest.title(), 1, MAX_PULL_REQUEST_TITLE_LENGTH, "title");
        String pullRequestBody = createPullRequestRequest.body() == null ? "" : createPullRequestRequest.body();
        if (pullRequestBody.length() > MAX_PULL_REQUEST_BODY_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "body must be at most 10000 characters");
        }
        WorkspaceChangeContext workspaceChangeContext = requireCommittingChangeContext(actingUserAccountId, workspaceId);
        WorkspaceProjectCoordinates projectCoordinates = workspaceChangeContext.projectCoordinates();

        String headBranchName = withWorkspaceGitLock(workspaceId, () -> requireValidBranchNameOrCurrent(
                workspaceChangeContext, createPullRequestRequest.branchName()));
        requireOwnBranch(workspaceChangeContext, headBranchName);
        // Feature T: the commit the pull request shows (the head branch's tip) must have passed its tests.
        withWorkspaceGitLock(workspaceId, () -> {
            String headSha = runGitStep(() -> workspaceGitService.getBranchHeadSha(
                            workspaceChangeContext.workspaceGitLocation(), headBranchName),
                    HttpStatus.CONFLICT, "Could not read the branch", workspaceId);
            testGate.requireReleasable(actingUserAccountId, workspaceId, projectCoordinates.sharedProjectId(),
                    "pull request", headBranchName, headSha, createPullRequestRequest.bypassReason());
            return headSha;
        });
        String baseBranchName = isBlank(createPullRequestRequest.baseBranchName())
                ? projectCoordinates.defaultBranchName()
                : createPullRequestRequest.baseBranchName().trim();
        if (!branchNamePolicy.isValidBranchName(baseBranchName)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid baseBranchName");
        }
        if (baseBranchName.equals(headBranchName)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Base and head branch must be different");
        }

        String repositoryAccessToken = requireRepositoryAccessToken(projectCoordinates);
        if (!remoteBranchExists(projectCoordinates, baseBranchName, repositoryAccessToken, workspaceId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Base branch does not exist on GitHub");
        }
        if (!remoteBranchExists(projectCoordinates, headBranchName, repositoryAccessToken, workspaceId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Push the branch before opening a pull request");
        }

        GithubPullRequestResponse pullRequestResponse = openPullRequestOnGithub(workspaceChangeContext,
                headBranchName, baseBranchName, pullRequestTitle, pullRequestBody);
        auditService.recordAuditEvent(AuditEventType.PULL_REQUEST_OPENED, actingUserAccountId,
                projectCoordinates.sharedProjectId(),
                headBranchName + " -> " + baseBranchName + " PR #" + pullRequestResponse.number());
        return new CreatePullRequestResponse(pullRequestResponse.number(), pullRequestResponse.htmlUrl(),
                headBranchName, baseBranchName);
    }

    // ---------- checks ----------

    /** Feature O3: a change to code (branch, discard, commit, push, pull request): read-only roles get 403. */
    private WorkspaceChangeContext requireWritableChangeContext(Long actingUserAccountId, String workspaceId) {
        WorkspaceChangeContext workspaceChangeContext = requireWorkspaceChangeContext(actingUserAccountId, workspaceId);
        workspaceChangeContext.projectAccessGrant().requireCodeWrite();
        return workspaceChangeContext;
    }

    /** Branch, commit, push, pull request: also the caller's GitHub identity (BS-B2: none linked → 409). */
    private WorkspaceChangeContext requireCommittingChangeContext(Long actingUserAccountId, String workspaceId) {
        WorkspaceChangeContext workspaceChangeContext = requireWritableChangeContext(actingUserAccountId, workspaceId);
        GithubCommitIdentity.requireOf(workspaceChangeContext.actingUserAccount());
        return workspaceChangeContext;
    }

    /** 404 not mine / no project access, 409 not READY; plus the repo facts and the caller's identity. */
    private WorkspaceChangeContext requireWorkspaceChangeContext(Long actingUserAccountId, String workspaceId) {
        WorkspaceAccessContext workspaceAccessContext =
                workspaceService.requireWorkspaceAccess(actingUserAccountId, workspaceId);
        WorkspaceProjectCoordinates projectCoordinates = workspaceRepository
                .findWorkspaceProjectCoordinates(companyContext.requireCompanyId(), workspaceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found"));
        WorkspaceGitLocation workspaceGitLocation = workspaceStorageLocator.gitLocationOf(
                workspaceId, workspaceAccessContext.workspaceDirectoryPath());
        return new WorkspaceChangeContext(workspaceAccessContext, projectCoordinates, workspaceGitLocation,
                userAccountService.getUserAccountById(companyContext.requireCompanyId(), actingUserAccountId));
    }

    /** Only branches the caller created in SecureDev; never the default branch. */
    private void requireOwnBranch(WorkspaceChangeContext workspaceChangeContext, String branchName) {
        WorkspaceProjectCoordinates projectCoordinates = workspaceChangeContext.projectCoordinates();
        if (branchName.equals(projectCoordinates.defaultBranchName())) {
            denyAccess(workspaceChangeContext, "default branch: " + branchName,
                    "Changes can't go to the default branch; create your own branch first");
        }
        Long actingUserAccountId = workspaceChangeContext.projectAccessGrant().userAccountId();
        boolean ownedByCaller = workspaceBranchRepository
                .findByCompanyIdAndSharedProjectIdAndBranchName(companyContext.requireCompanyId(), projectCoordinates.sharedProjectId(), branchName)
                .filter(workspaceBranch -> workspaceBranch.getOwnerUserAccountId().equals(actingUserAccountId))
                .isPresent();
        if (!ownedByCaller) {
            denyAccess(workspaceChangeContext, "branch not owned: " + branchName,
                    "You can only use branches you created in SecureDev");
        }
    }

    /** Visible to the caller: the shared folder, or a read-only build file (listed and diffed, never committed). */
    private void requirePathInScope(WorkspaceChangeContext workspaceChangeContext, String normalizedRelativePath) {
        if (!workspaceChangeContext.projectAccessGrant().allowsReadPath(normalizedRelativePath)) {
            denyAccess(workspaceChangeContext, "path outside share: " + AuditedPaths.of(normalizedRelativePath),
                    "This path is not shared with you");
        }
    }

    /** A commit may never include a read-only build file of a folder member. */
    private void requireCommittablePath(WorkspaceChangeContext workspaceChangeContext, String normalizedRelativePath) {
        if (workspaceChangeContext.projectAccessGrant().isReadOnlyPath(normalizedRelativePath)) {
            denyAccess(workspaceChangeContext, "read-only build file: " + AuditedPaths.of(normalizedRelativePath),
                    BUILD_FILES_READ_ONLY_MESSAGE);
        }
        requirePathInScope(workspaceChangeContext, normalizedRelativePath);
    }

    /** All uncommitted changes; 403 if any of them is outside what the caller may see. */
    private List<GitChangedFile> listChangedFilesInScope(WorkspaceChangeContext workspaceChangeContext) {
        List<GitChangedFile> changedFiles = runGitStep(
                () -> workspaceWorkTreeGuard.whileContainerPaused(
                        workspaceChangeContext.workspaceAccessContext().workspaceId(), List.of(),
                        () -> workspaceGitService.listChangedFiles(workspaceChangeContext.workspaceGitLocation())),
                HttpStatus.CONFLICT, "Could not read the workspace changes",
                workspaceChangeContext.workspaceAccessContext().workspaceId());
        for (GitChangedFile changedFile : changedFiles) {
            requirePathInScope(workspaceChangeContext, changedFile.path());
            if (changedFile.previousPath() != null) {
                requirePathInScope(workspaceChangeContext, changedFile.previousPath());
            }
        }
        return changedFiles;
    }

    /** null/empty = every changed path; otherwise each requested path must be in scope and have changes. */
    private List<String> selectCommitPaths(WorkspaceChangeContext workspaceChangeContext,
                                           List<GitChangedFile> changedFiles, List<String> requestedPaths) {
        Set<String> commitPaths = new LinkedHashSet<>();
        if (requestedPaths == null || requestedPaths.isEmpty()) {
            for (GitChangedFile changedFile : changedFiles) {
                requireCommittablePath(workspaceChangeContext, changedFile.path());
                commitPaths.add(changedFile.path());
                if (changedFile.previousPath() != null) {
                    requireCommittablePath(workspaceChangeContext, changedFile.previousPath());
                    commitPaths.add(changedFile.previousPath());
                }
            }
            return new ArrayList<>(commitPaths);
        }
        for (String requestedPath : requestedPaths) {
            String normalizedRequestedPath = normalizeRequestedPath(requestedPath);
            requireCommittablePath(workspaceChangeContext, normalizedRequestedPath);
            boolean hasChanges = changedFiles.stream().anyMatch(changedFile ->
                    isSameOrInside(changedFile.path(), normalizedRequestedPath)
                            || (changedFile.previousPath() != null
                            && isSameOrInside(changedFile.previousPath(), normalizedRequestedPath)));
            if (!hasChanges) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "No changes in path: " + normalizedRequestedPath);
            }
            commitPaths.add(normalizedRequestedPath);
        }
        return new ArrayList<>(commitPaths);
    }

    /** Workspace-relative path with "/"; 400 for absolute, "..", ".git" or invalid paths. */
    private static String normalizeRequestedPath(String requestedPath) {
        if (requestedPath == null || requestedPath.isBlank()
                || requestedPath.indexOf('\0') >= 0 || requestedPath.indexOf('\\') >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid path");
        }
        Path parsedPath;
        try {
            parsedPath = Paths.get(requestedPath.trim());
        } catch (InvalidPathException invalidPath) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid path");
        }
        if (parsedPath.isAbsolute()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Path must be relative");
        }
        String normalizedPath = parsedPath.normalize().toString().replace('\\', '/');
        if (normalizedPath.isEmpty() || normalizedPath.equals("..") || normalizedPath.startsWith("../")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Path is outside the workspace");
        }
        // Raw segments too, so ".git/../x" is refused; case-insensitive (".GIT" is ".git" on macOS disks).
        for (String pathSegment : (requestedPath.trim() + "/" + normalizedPath).split("/")) {
            if (pathSegment.equalsIgnoreCase(GIT_DIRECTORY_NAME)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid path");
            }
        }
        return normalizedPath;
    }

    private String requireValidBranchNameOrCurrent(WorkspaceChangeContext workspaceChangeContext,
                                                   String requestedBranchName) {
        if (isBlank(requestedBranchName)) {
            return requireCurrentBranchName(workspaceChangeContext);
        }
        String branchName = requestedBranchName.trim();
        if (!branchNamePolicy.isValidBranchName(branchName)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid branchName");
        }
        return branchName;
    }

    private String requireCurrentBranchName(WorkspaceChangeContext workspaceChangeContext) {
        return runGitStep(
                () -> workspaceGitService.getCurrentBranchName(workspaceChangeContext.workspaceGitLocation()),
                HttpStatus.CONFLICT, "The workspace is not on a branch",
                workspaceChangeContext.workspaceAccessContext().workspaceId());
    }

    private void requireLocalBranch(WorkspaceChangeContext workspaceChangeContext, String branchName) {
        boolean hasLocalBranch = runGitStep(
                () -> workspaceGitService.hasLocalBranch(workspaceChangeContext.workspaceGitLocation(), branchName),
                HttpStatus.CONFLICT, "Could not read the workspace branches",
                workspaceChangeContext.workspaceAccessContext().workspaceId());
        if (!hasLocalBranch) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This branch is not in your workspace");
        }
    }

    private static String requireCommitMessage(CommitRequest commitRequest) {
        if (commitRequest == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        return requireLength(commitRequest.message(), 1, MAX_COMMIT_MESSAGE_LENGTH, "message");
    }

    private static String requireLength(String value, int minLength, int maxLength, String fieldName) {
        if (value == null || value.isBlank() || value.length() < minLength || value.length() > maxLength) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    fieldName + " must be " + minLength + "-" + maxLength + " characters");
        }
        return value;
    }

    // ---------- GitHub ----------

    private String requireRepositoryAccessToken(WorkspaceProjectCoordinates projectCoordinates) {
        if (projectCoordinates.githubAppInstallationId() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Ask the owner to reconnect this project with the SecureDev GitHub App");
        }
        try {
            return githubAppInstallationTokenProvider.getRepositoryAccessToken(
                    projectCoordinates.githubAppInstallationId(), projectCoordinates.githubRepoName());
        } catch (RestClientException tokenFailure) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not get GitHub access for this repository");
        }
    }

    private boolean remoteBranchExists(WorkspaceProjectCoordinates projectCoordinates, String branchName,
                                       String repositoryAccessToken, String workspaceId) {
        return runGitStep(
                () -> workspaceGitService.remoteBranchExists(
                        projectCoordinates.githubRepoFullName(), branchName, repositoryAccessToken),
                HttpStatus.BAD_GATEWAY, "Could not read branches from GitHub", workspaceId);
    }

    private GithubPullRequestResponse openPullRequestOnGithub(WorkspaceChangeContext workspaceChangeContext,
                                                              String headBranchName, String baseBranchName,
                                                              String pullRequestTitle, String pullRequestBody) {
        WorkspaceProjectCoordinates projectCoordinates = workspaceChangeContext.projectCoordinates();
        // The PR is opened by the App bot, so name the member who asked for it.
        String pullRequestBodyWithAttribution = (pullRequestBody.isBlank() ? "" : pullRequestBody + "\n\n---\n")
                + "Opened via SecureDev by @" + workspaceChangeContext.actingUserAccount().getGithubLogin();
        GithubPullRequestResponse pullRequestResponse;
        try {
            String pullRequestAccessToken = githubAppInstallationTokenProvider.getPullRequestAccessToken(
                    projectCoordinates.githubAppInstallationId(), projectCoordinates.githubRepoName());
            pullRequestResponse = githubAppClient.createPullRequest(
                    projectCoordinates.githubRepoOwner(), projectCoordinates.githubRepoName(),
                    headBranchName, baseBranchName, pullRequestTitle, pullRequestBodyWithAttribution,
                    pullRequestAccessToken);
        } catch (RestClientResponseException githubRefused) {
            // By status code, not exception subclass: Spring 7 no longer throws UnprocessableEntity for 422.
            int githubStatusCode = githubRefused.getStatusCode().value();
            if (githubStatusCode == HttpStatus.UNPROCESSABLE_CONTENT.value()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "GitHub could not open the pull request (one may already exist, or there are no new commits)");
            }
            if (githubStatusCode == HttpStatus.FORBIDDEN.value() || githubStatusCode == HttpStatus.NOT_FOUND.value()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "Could not open the pull request on GitHub (does the App have 'Pull requests: write'?)");
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not open the pull request on GitHub");
        } catch (RestClientException githubFailure) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not open the pull request on GitHub");
        }
        if (pullRequestResponse == null || pullRequestResponse.number() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub returned no pull request");
        }
        return pullRequestResponse;
    }

    // ---------- helpers ----------

    /** Records ACCESS_DENIED (never contents) and answers 403. */
    private void denyAccess(WorkspaceChangeContext workspaceChangeContext, String auditTargetDescription,
                            String safeMessage) {
        ProjectAccessGrant projectAccessGrant = workspaceChangeContext.projectAccessGrant();
        auditService.recordAuditEvent(AuditEventType.ACCESS_DENIED, projectAccessGrant.userAccountId(),
                projectAccessGrant.sharedProjectId(), auditTargetDescription);
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, safeMessage);
    }

    /** Runs a git step; git failures become a safe HTTP error (details only in the server log). */
    private static <T> T runGitStep(Supplier<T> gitStep, HttpStatus failureStatus, String safeMessage,
                                    String workspaceId) {
        try {
            return gitStep.get();
        } catch (GitAuthenticationFailedException tokenRejected) {
            LOGGER.warn("Git step failed in workspace {}: {}", workspaceId, tokenRejected.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, GitAuthenticationFailedException.SAFE_MESSAGE);
        } catch (IllegalStateException gitFailure) {
            LOGGER.warn("Git step failed in workspace {}: {}", workspaceId, gitFailure.getMessage());
            throw new ResponseStatusException(failureStatus, safeMessage);
        }
    }

    private <T> T withWorkspaceGitLock(String workspaceId, Supplier<T> gitAction) {
        return workspaceGitLocks.withWorkspaceGitLock(workspaceId, gitAction);
    }

    private static boolean isSameOrInside(String path, String folderOrFilePath) {
        return path.equals(folderOrFilePath) || path.startsWith(folderOrFilePath + "/");
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** Everything one request needs about the workspace, its project and the caller. */
    private record WorkspaceChangeContext(
            WorkspaceAccessContext workspaceAccessContext,
            WorkspaceProjectCoordinates projectCoordinates,
            WorkspaceGitLocation workspaceGitLocation,
            UserAccount actingUserAccount
    ) {

        ProjectAccessGrant projectAccessGrant() {
            return workspaceAccessContext.projectAccessGrant();
        }
    }
}
