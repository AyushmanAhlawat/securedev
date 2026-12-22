package com.securedev.backend.workspace;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectAccessPolicy;
import com.securedev.backend.project.ProjectBuildFilesChangedEvent;
import com.securedev.backend.terminal.WorkspaceWorkTreeGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Paths;
import java.util.List;

@Service
public class WorkspaceBuildFilesSyncServiceImpl implements WorkspaceBuildFilesSyncService {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceBuildFilesSyncServiceImpl.class);

    private final WorkspaceRepository workspaceRepository;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final WorkspaceGitService workspaceGitService;
    private final WorkspaceStorageLocator workspaceStorageLocator;
    private final WorkspaceGitLocks workspaceGitLocks;
    /** Feature C2 (G3): the sparse checkout writes while the workspace container is paused. */
    private final WorkspaceWorkTreeGuard workspaceWorkTreeGuard;
    private final CompanyContext companyContext;

    public WorkspaceBuildFilesSyncServiceImpl(WorkspaceRepository workspaceRepository,
                                              ProjectAccessPolicy projectAccessPolicy,
                                              WorkspaceGitService workspaceGitService,
                                              WorkspaceStorageLocator workspaceStorageLocator,
                                              WorkspaceGitLocks workspaceGitLocks,
                                              WorkspaceWorkTreeGuard workspaceWorkTreeGuard,
                                              CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.workspaceRepository = workspaceRepository;
        this.projectAccessPolicy = projectAccessPolicy;
        this.workspaceGitService = workspaceGitService;
        this.workspaceStorageLocator = workspaceStorageLocator;
        this.workspaceGitLocks = workspaceGitLocks;
        this.workspaceWorkTreeGuard = workspaceWorkTreeGuard;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onProjectBuildFilesChanged(ProjectBuildFilesChangedEvent projectBuildFilesChangedEvent) {
        int updatedCount = applyBuildFilesToMemberWorkspaces(projectBuildFilesChangedEvent.sharedProjectId());
        LOGGER.info("Project {}: build files applied to {} member workspace(s)",
                projectBuildFilesChangedEvent.sharedProjectId(), updatedCount);
    }

    @Override
    public int applyBuildFilesToMemberWorkspaces(Long sharedProjectId) {
        int updatedCount = 0;
        for (WorkspaceIdAndUser readyWorkspace : findReadyWorkspaces(sharedProjectId)) {
            if (applyBuildFiles(sharedProjectId, readyWorkspace)) {
                updatedCount++;
            }
        }
        return updatedCount;
    }

    private List<WorkspaceIdAndUser> findReadyWorkspaces(Long sharedProjectId) {
        return workspaceRepository.findAllInProjectWithStatus(companyContext.requireCompanyId(), sharedProjectId, WorkspaceStatus.READY).stream()
                .map(workspace -> new WorkspaceIdAndUser(workspace.getWorkspaceId(),
                        workspace.getWorkspaceUserAccount().getUserAccountId(), workspace.getWorkspaceDirectoryPath()))
                .toList();
    }

    /** Owners / whole-project members are skipped: their work tree already has everything. */
    private boolean applyBuildFiles(Long sharedProjectId, WorkspaceIdAndUser readyWorkspace) {
        try {
            ProjectAccessGrant projectAccessGrant =
                    projectAccessPolicy.requireProjectMembership(readyWorkspace.userAccountId(), sharedProjectId);
            if (projectAccessGrant.sharedFolderPath() == null) {
                return false;
            }
            List<String> sparsePaths = new java.util.ArrayList<>(projectAccessGrant.readOnlyFileNames());
            sparsePaths.add(projectAccessGrant.sharedFolderPath() + "/");
            workspaceGitLocks.withWorkspaceGitLock(readyWorkspace.workspaceId(), () ->
                    workspaceWorkTreeGuard.whileContainerPaused(readyWorkspace.workspaceId(), sparsePaths, () -> {
                        workspaceGitService.applySparseCheckout(
                                workspaceStorageLocator.gitLocationOf(readyWorkspace.workspaceId(),
                                        Paths.get(readyWorkspace.workspaceDirectoryPath())),
                                projectAccessGrant.sharedFolderPath(), projectAccessGrant.readOnlyFileNames());
                        return null;
                    }));
            return true;
        } catch (ResponseStatusException | IllegalStateException applyFailure) {
            // Git messages are already redacted; only the class is logged here.
            LOGGER.warn("Build files not applied to workspace {} ({})", readyWorkspace.workspaceId(),
                    applyFailure.getClass().getSimpleName());
            return false;
        }
    }

    private record WorkspaceIdAndUser(String workspaceId, Long userAccountId, String workspaceDirectoryPath) {
    }
}
