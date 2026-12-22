package com.securedev.backend.workspace;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.terminal.WorkspaceWorkTreeGuard;
import com.securedev.backend.git.GitChangedFile;
import com.securedev.backend.git.GitCommitAuthor;
import com.securedev.backend.git.GitMergeOutcome;
import com.securedev.backend.git.GitMergeResult;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.git.WorkspaceGitLocation;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.workspace.dto.WorkspaceSyncStatusResponse;
import com.securedev.backend.workspace.dto.WorkspaceUpdateResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;

@Service
public class WorkspaceSyncServiceImpl implements WorkspaceSyncService {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceSyncServiceImpl.class);
    static final String SYNC_UNAVAILABLE_MESSAGE = "Could not compare the workspace with the default branch";
    static final String UPDATE_FAILED_MESSAGE = "Could not update the workspace from the default branch";
    static final String COMMIT_FIRST_MESSAGE = "Commit your changes first";
    static final String DISCARD_BUILD_FILES_MESSAGE = "Build files were changed \u2014 discard them to update";
    private static final int SHORT_COMMIT_ID_LENGTH = 7;

    private final WorkspaceService workspaceService;
    private final WorkspaceRepository workspaceRepository;
    private final WorkspaceStorageLocator workspaceStorageLocator;
    private final WorkspaceGitService workspaceGitService;
    private final RepositoryMirrorService repositoryMirrorService;
    private final WorkspaceGitLocks workspaceGitLocks;
    private final UserAccountService userAccountService;
    private final AuditService auditService;
    /** Feature C2 (G3): git touching the work tree runs while the workspace container is paused. */
    private final WorkspaceWorkTreeGuard workspaceWorkTreeGuard;
    private final CompanyContext companyContext;

    public WorkspaceSyncServiceImpl(WorkspaceService workspaceService,
                                    WorkspaceRepository workspaceRepository,
                                    WorkspaceStorageLocator workspaceStorageLocator,
                                    WorkspaceGitService workspaceGitService,
                                    RepositoryMirrorService repositoryMirrorService,
                                    WorkspaceGitLocks workspaceGitLocks,
                                    UserAccountService userAccountService,
                                    AuditService auditService,
                                    WorkspaceWorkTreeGuard workspaceWorkTreeGuard,
                                    CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.workspaceService = workspaceService;
        this.workspaceRepository = workspaceRepository;
        this.workspaceStorageLocator = workspaceStorageLocator;
        this.workspaceGitService = workspaceGitService;
        this.repositoryMirrorService = repositoryMirrorService;
        this.workspaceGitLocks = workspaceGitLocks;
        this.userAccountService = userAccountService;
        this.auditService = auditService;
        this.workspaceWorkTreeGuard = workspaceWorkTreeGuard;
    }

    @Override
    public WorkspaceSyncStatusResponse getWorkspaceSyncStatus(Long actingUserAccountId, String workspaceId) {
        WorkspaceSyncTarget syncTarget = requireSyncTarget(actingUserAccountId, workspaceId);
        return workspaceGitLocks.withWorkspaceGitLock(workspaceId, () -> runGitStep(workspaceId, SYNC_UNAVAILABLE_MESSAGE, () -> {
            fetchDefaultBranch(syncTarget);
            return readSyncStatus(syncTarget);
        }));
    }

    @Override
    public WorkspaceUpdateResponse updateFromDefaultBranch(Long actingUserAccountId, String workspaceId) {
        WorkspaceSyncTarget syncTarget = requireSyncTarget(actingUserAccountId, workspaceId);
        UserAccount actingUserAccount = userAccountService.getUserAccountById(companyContext.requireCompanyId(), actingUserAccountId);
        GitCommitAuthor commitAuthor = GitCommitAuthor.ofGithubUser(actingUserAccount.getGithubLogin(),
                actingUserAccount.getGithubUserId());
        WorkspaceGitLocation workspaceGitLocation = syncTarget.workspaceGitLocation();

        // The same lock as commit, push and the build-files sync: nothing else runs git here meanwhile.
        return workspaceGitLocks.withWorkspaceGitLock(workspaceId, () -> {
            runGitStep(workspaceId, SYNC_UNAVAILABLE_MESSAGE, () -> {
                fetchDefaultBranch(syncTarget);
                return null;
            });
            requireNoUncommittedChanges(syncTarget);
            String upstreamRef = WorkspaceGitService.upstreamRefOf(syncTarget.defaultBranchName());
            // Every path the merge writes is checked for a linked folder while the container is paused.
            GitMergeResult mergeResult = runGitStep(workspaceId, UPDATE_FAILED_MESSAGE, () ->
                    workspaceWorkTreeGuard.whileContainerPaused(workspaceId,
                            workspaceGitService.listIncomingChangedPaths(workspaceGitLocation, upstreamRef).paths(),
                            () -> workspaceGitService.mergeDefaultBranchIntoCurrent(workspaceGitLocation, upstreamRef,
                                    commitAuthor)));
            if (mergeResult.outcome() == GitMergeOutcome.CONFLICT) {
                throw rejectConflictingUpdate(actingUserAccountId, syncTarget, mergeResult);
            }
            reapplySharedFolderAndBuildFiles(syncTarget);
            if (mergeResult.outcome() != GitMergeOutcome.UP_TO_DATE) {
                auditService.recordAuditEvent(AuditEventType.WORKSPACE_UPDATED_FROM_DEFAULT_BRANCH,
                        actingUserAccountId, syncTarget.sharedProjectId(), workspaceId + ": "
                                + mergeResult.outcome() + " " + shortCommitId(mergeResult.headCommitId()));
            }
            return new WorkspaceUpdateResponse(mergeResult.outcome().name(), mergeResult.headCommitId());
        });
    }

    /** Never discards anything itself: build files only → the member discards them (K12) and retries. */
    private void requireNoUncommittedChanges(WorkspaceSyncTarget syncTarget) {
        List<GitChangedFile> uncommittedChanges = runGitStep(syncTarget.workspaceId(), UPDATE_FAILED_MESSAGE,
                () -> workspaceWorkTreeGuard.whileContainerPaused(syncTarget.workspaceId(), List.of(),
                        () -> workspaceGitService.listChangedFiles(syncTarget.workspaceGitLocation())));
        if (uncommittedChanges.isEmpty()) {
            return;
        }
        ProjectAccessGrant projectAccessGrant = syncTarget.projectAccessGrant();
        boolean onlyBuildFilesChanged = uncommittedChanges.stream().allMatch(changedFile ->
                projectAccessGrant.isReadOnlyPath(changedFile.path())
                        && (changedFile.previousPath() == null || projectAccessGrant.isReadOnlyPath(changedFile.previousPath())));
        throw new ResponseStatusException(HttpStatus.CONFLICT,
                onlyBuildFilesChanged ? DISCARD_BUILD_FILES_MESSAGE : COMMIT_FIRST_MESSAGE);
    }

    /** Audits the count only; the 409 lists only paths inside the caller's shared folder. */
    private WorkspaceUpdateConflictException rejectConflictingUpdate(Long actingUserAccountId,
                                                                     WorkspaceSyncTarget syncTarget,
                                                                     GitMergeResult mergeResult) {
        auditService.recordAuditEvent(AuditEventType.WORKSPACE_UPDATE_CONFLICT, actingUserAccountId,
                syncTarget.sharedProjectId(),
                syncTarget.workspaceId() + ": " + mergeResult.conflictingPaths().size() + " files");
        List<String> visibleConflictingPaths = mergeResult.conflictingPaths().stream()
                .filter(syncTarget.projectAccessGrant()::allowsPath)
                .toList();
        return new WorkspaceUpdateConflictException(visibleConflictingPaths);
    }

    /**
     * Folder members: the merge keeps the sparse patterns, but re-applying them brings in build files the owner
     * listed before they existed on the default branch. A failure here never undoes the (finished) merge.
     */
    private void reapplySharedFolderAndBuildFiles(WorkspaceSyncTarget syncTarget) {
        ProjectAccessGrant projectAccessGrant = syncTarget.projectAccessGrant();
        if (projectAccessGrant.sharedFolderPath() == null) {
            return;
        }
        List<String> sparsePaths = new java.util.ArrayList<>(projectAccessGrant.readOnlyFileNames());
        sparsePaths.add(projectAccessGrant.sharedFolderPath() + "/");
        try {
            workspaceWorkTreeGuard.whileContainerPaused(syncTarget.workspaceId(), sparsePaths, () -> {
                workspaceGitService.applySparseCheckout(syncTarget.workspaceGitLocation(),
                        projectAccessGrant.sharedFolderPath(), projectAccessGrant.readOnlyFileNames());
                return null;
            });
        } catch (IllegalStateException applyFailure) {
            LOGGER.warn("Build files not re-applied after update in workspace {} ({})", syncTarget.workspaceId(),
                    applyFailure.getClass().getSimpleName());
        }
    }

    private static String shortCommitId(String commitId) {
        return commitId.length() > SHORT_COMMIT_ID_LENGTH ? commitId.substring(0, SHORT_COMMIT_ID_LENGTH) : commitId;
    }

    private WorkspaceSyncStatusResponse readSyncStatus(WorkspaceSyncTarget syncTarget) {
        WorkspaceGitLocation workspaceGitLocation = syncTarget.workspaceGitLocation();
        String upstreamRef = WorkspaceGitService.upstreamRefOf(syncTarget.defaultBranchName());
        int commitsBehind = workspaceGitService.countCommitsBehind(workspaceGitLocation, upstreamRef);
        List<String> incomingPaths = commitsBehind == 0
                ? List.of()
                : workspaceGitService.listIncomingChangedPaths(workspaceGitLocation, upstreamRef).paths();
        ProjectAccessGrant projectAccessGrant = syncTarget.projectAccessGrant();
        int changedFilesInYourFolder = (int) incomingPaths.stream().filter(projectAccessGrant::allowsPath).count();
        List<GitChangedFile> uncommittedChanges = workspaceWorkTreeGuard.whileContainerPaused(syncTarget.workspaceId(),
                List.of(), () -> workspaceGitService.listChangedFiles(workspaceGitLocation));
        boolean buildFilesChanged = uncommittedChanges.stream()
                .anyMatch(changedFile -> projectAccessGrant.isReadOnlyPath(changedFile.path()));
        return new WorkspaceSyncStatusResponse(syncTarget.workspaceId(),
                workspaceGitService.getCurrentBranchName(workspaceGitLocation), syncTarget.defaultBranchName(),
                commitsBehind, incomingPaths.size(), changedFilesInYourFolder, uncommittedChanges.size(),
                buildFilesChanged);
    }

    /** Access checks first (404/409), then what git needs. */
    WorkspaceSyncTarget requireSyncTarget(Long actingUserAccountId, String workspaceId) {
        WorkspaceAccessContext workspaceAccessContext =
                workspaceService.requireWorkspaceAccess(actingUserAccountId, workspaceId);
        WorkspaceProjectCoordinates projectCoordinates = workspaceRepository.findWorkspaceProjectCoordinates(companyContext.requireCompanyId(), workspaceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found"));
        Path repositoryMirrorPath = repositoryMirrorService.findRepositoryMirrorPath(projectCoordinates.sharedProjectId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, SYNC_UNAVAILABLE_MESSAGE));
        return new WorkspaceSyncTarget(workspaceId, projectCoordinates.sharedProjectId(),
                projectCoordinates.defaultBranchName(),
                workspaceStorageLocator.gitLocationOf(workspaceId, workspaceAccessContext.workspaceDirectoryPath()),
                repositoryMirrorPath, workspaceAccessContext.projectAccessGrant());
    }

    private void fetchDefaultBranch(WorkspaceSyncTarget syncTarget) {
        workspaceGitService.fetchDefaultBranchFromMirror(syncTarget.workspaceGitLocation(),
                syncTarget.repositoryMirrorPath(), syncTarget.defaultBranchName());
    }

    /** git messages are already redacted; still, only a fixed text leaves this service. */
    private static <T> T runGitStep(String workspaceId, String safeMessage, Supplier<T> gitStep) {
        try {
            return gitStep.get();
        } catch (IllegalStateException | IllegalArgumentException gitFailure) {
            LOGGER.warn("Sync step failed in workspace {} ({})", workspaceId, gitFailure.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.CONFLICT, safeMessage);
        }
    }

    /** INTERNAL: paths are never sent out. */
    record WorkspaceSyncTarget(String workspaceId, Long sharedProjectId, String defaultBranchName, WorkspaceGitLocation workspaceGitLocation,
                               Path repositoryMirrorPath, ProjectAccessGrant projectAccessGrant) {

        @Override
        public String toString() {
            return "WorkspaceSyncTarget[" + workspaceId + "]";
        }
    }
}
