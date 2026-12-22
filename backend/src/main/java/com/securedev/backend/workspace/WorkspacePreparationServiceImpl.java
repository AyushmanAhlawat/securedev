package com.securedev.backend.workspace;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.config.WorkspaceAsyncConfig;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.git.WorkspaceGitLocation;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectAccessPolicy;
import com.securedev.backend.project.SharedProject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.nio.file.Paths;

@Service
public class WorkspacePreparationServiceImpl implements WorkspacePreparationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspacePreparationServiceImpl.class);

    private final WorkspaceRepository workspaceRepository;
    private final GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;
    private final RepositoryMirrorService repositoryMirrorService;
    private final WorkspaceGitService workspaceGitService;
    private final AuditService auditService;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final WorkspaceStorageLocator workspaceStorageLocator;
    /**
     * Each DB step is its own short transaction. REQUIRES_NEW also matters when called from an
     * AFTER_COMMIT listener, where a plain transaction would join the already-committed one.
     */
    private final TransactionTemplate newTransactionTemplate;
    private final CompanyContext companyContext;

    public WorkspacePreparationServiceImpl(WorkspaceRepository workspaceRepository,
                                           GithubAppInstallationTokenProvider githubAppInstallationTokenProvider,
                                           RepositoryMirrorService repositoryMirrorService,
                                           WorkspaceGitService workspaceGitService,
                                           AuditService auditService,
                                           ProjectAccessPolicy projectAccessPolicy,
                                           WorkspaceStorageLocator workspaceStorageLocator,
                                           PlatformTransactionManager transactionManager,
                                           CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.workspaceRepository = workspaceRepository;
        this.githubAppInstallationTokenProvider = githubAppInstallationTokenProvider;
        this.repositoryMirrorService = repositoryMirrorService;
        this.workspaceGitService = workspaceGitService;
        this.auditService = auditService;
        this.projectAccessPolicy = projectAccessPolicy;
        this.workspaceStorageLocator = workspaceStorageLocator;
        this.newTransactionTemplate = new TransactionTemplate(transactionManager);
        this.newTransactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    @Async(WorkspaceAsyncConfig.WORKSPACE_PREPARATION_EXECUTOR)
    public void prepareWorkspace(WorkspacePreparationRequestedEvent workspacePreparationRequestedEvent) {
        String workspaceId = workspacePreparationRequestedEvent.workspaceId();
        WorkspacePreparationDetails preparationDetails;
        try {
            preparationDetails = newTransactionTemplate.execute(transactionStatus -> loadPreparationDetails(workspaceId));
        } catch (RuntimeException loadFailure) {
            // e.g. the member was removed before the worker started.
            changeWorkspaceStatus(workspaceId, WorkspaceStatus.FAILED);
            LOGGER.warn("Workspace {} preparation could not start: {}", workspaceId,
                    loadFailure.getClass().getSimpleName());
            return;
        }
        if (preparationDetails == null) {
            return; // deleted meanwhile, or no longer CREATING
        }
        Path workspaceDirectoryPath = Paths.get(preparationDetails.workspaceDirectoryPath());
        WorkspaceGitLocation workspaceGitLocation =
                workspaceStorageLocator.gitLocationOf(workspaceId, workspaceDirectoryPath);
        if (hasLegacyGitDirectory(workspaceDirectoryPath)) {
            // Old layout that could not be migrated: it may hold uncommitted work, so never wipe it here.
            changeWorkspaceStatus(workspaceId, WorkspaceStatus.FAILED);
            LOGGER.warn("Workspace {} still uses the old .git layout; left untouched and marked FAILED", workspaceId);
            return;
        }

        try {
            // Leftovers of an earlier failed attempt (never a workspace that was READY: see the check above).
            deleteDirectoryQuietly(workspaceDirectoryPath);
            deleteDirectoryQuietly(workspaceGitLocation.gitStorePath());
            Files.createDirectories(workspaceDirectoryPath.getParent());
            Files.createDirectories(workspaceGitLocation.gitStorePath().getParent());
            // 1-hour token for THIS repo only (never stored or logged).
            String repositoryAccessToken = githubAppInstallationTokenProvider.getRepositoryAccessToken(
                    preparationDetails.githubAppInstallationId(), preparationDetails.githubRepoName());
            Path repositoryMirrorPath = repositoryMirrorService.ensureFreshRepositoryMirror(
                    preparationDetails.sharedProjectId(), preparationDetails.githubRepoFullName(),
                    repositoryAccessToken);
            workspaceGitService.cloneWorkspaceFromMirror(repositoryMirrorPath,
                    preparationDetails.defaultBranchName(), preparationDetails.githubRepoFullName(),
                    workspaceGitLocation, preparationDetails.sharedFolderPath(), preparationDetails.readOnlyFileNames());
        } catch (Exception preparationException) {
            deleteDirectoryQuietly(workspaceDirectoryPath);
            deleteDirectoryQuietly(workspaceGitLocation.gitStorePath());
            changeWorkspaceStatus(workspaceId, WorkspaceStatus.FAILED);
            // Messages come from git output / HTTP status lines: no tokens. No stack trace on purpose.
            LOGGER.warn("Workspace {} preparation failed for {}: {}: {}", workspaceId,
                    preparationDetails.githubRepoFullName(),
                    preparationException.getClass().getSimpleName(), preparationException.getMessage());
            return;
        }

        changeWorkspaceStatus(workspaceId, WorkspaceStatus.READY);
        // Repo name + workspace id only: never tokens or file contents.
        auditService.recordAuditEvent(AuditEventType.REPOSITORY_CLONED,
                workspacePreparationRequestedEvent.actingUserAccountId(),
                workspacePreparationRequestedEvent.sharedProjectId(),
                preparationDetails.githubRepoFullName() + " -> " + workspaceId);
    }

    @Override
    public void markWorkspacePreparationFailed(String workspaceId) {
        changeWorkspaceStatus(workspaceId, WorkspaceStatus.FAILED);
    }

    @Override
    public int failInterruptedWorkspacePreparations() {
        Integer changedWorkspaceCount = newTransactionTemplate.execute(transactionStatus ->
                workspaceRepository.changeStatusOfAllWorkspaces(WorkspaceStatus.CREATING, WorkspaceStatus.FAILED));
        return changedWorkspaceCount == null ? 0 : changedWorkspaceCount;
    }

    private WorkspacePreparationDetails loadPreparationDetails(String workspaceId) {
        return workspaceRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId)
                .filter(workspace -> workspace.getStatus() == WorkspaceStatus.CREATING)
                .map(workspace -> {
                    SharedProject sharedProject = workspace.getSharedProject();
                    // The member's folder share decides what is checked out (null = whole repository),
                    // plus the project's read-only build files for folder members.
                    ProjectAccessGrant projectAccessGrant = projectAccessPolicy.requireProjectMembership(
                            workspace.getWorkspaceUserAccount().getUserAccountId(), sharedProject.getSharedProjectId());
                    return new WorkspacePreparationDetails(
                            workspace.getWorkspaceDirectoryPath(),
                            sharedProject.getSharedProjectId(),
                            sharedProject.getGithubRepoFullName(),
                            sharedProject.getGithubRepoName(),
                            sharedProject.getDefaultBranchName(),
                            sharedProject.getGithubAppInstallationId(),
                            projectAccessGrant.sharedFolderPath(),
                            projectAccessGrant.readOnlyFileNames());
                })
                .orElse(null);
    }

    private void changeWorkspaceStatus(String workspaceId, WorkspaceStatus newStatus) {
        try {
            newTransactionTemplate.executeWithoutResult(transactionStatus ->
                    workspaceRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId)
                            .ifPresent(workspace -> workspace.setStatus(newStatus)));
        } catch (RuntimeException databaseException) {
            LOGGER.error("Could not set workspace {} to {}: {}", workspaceId, newStatus,
                    databaseException.getClass().getSimpleName());
        }
    }

    /** A ".git" FOLDER in the work tree = workspace from before Feature H (see WorkspaceGitStoreMigration). */
    private static boolean hasLegacyGitDirectory(Path workspaceDirectoryPath) {
        return Files.isDirectory(workspaceDirectoryPath.resolve(".git"), LinkOption.NOFOLLOW_LINKS);
    }

    private static void deleteDirectoryQuietly(Path directoryPath) {
        try {
            FileSystemUtils.deleteRecursively(directoryPath);
        } catch (IOException ignored) {
            // best effort cleanup
        }
    }

    /** Plain values copied out of the entities, so no lazy loading happens outside a transaction. */
    private record WorkspacePreparationDetails(
            String workspaceDirectoryPath,
            Long sharedProjectId,
            String githubRepoFullName,
            String githubRepoName,
            String defaultBranchName,
            Long githubAppInstallationId,
            String sharedFolderPath,
            List<String> readOnlyFileNames
    ) {
    }
}
