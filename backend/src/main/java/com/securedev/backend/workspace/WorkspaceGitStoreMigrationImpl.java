package com.securedev.backend.workspace;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.git.WorkspaceGitLocation;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.terminal.WorkspaceWorkTreeGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Service
public class WorkspaceGitStoreMigrationImpl implements WorkspaceGitStoreMigration {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceGitStoreMigrationImpl.class);
    private static final String LEGACY_GIT_DIRECTORY_NAME = ".git";

    private final WorkspaceRepository workspaceRepository;
    private final WorkspaceStorageLocator workspaceStorageLocator;
    private final WorkspaceGitService workspaceGitService;
    private final WorkspacePreparationService workspacePreparationService;
    /** Feature C2 (G3): the move and the git check run while the workspace container is paused. */
    private final WorkspaceWorkTreeGuard workspaceWorkTreeGuard;
    private final CompanyContext companyContext;

    public WorkspaceGitStoreMigrationImpl(WorkspaceRepository workspaceRepository,
                                          WorkspaceStorageLocator workspaceStorageLocator,
                                          WorkspaceGitService workspaceGitService,
                                          WorkspacePreparationService workspacePreparationService,
                                          WorkspaceWorkTreeGuard workspaceWorkTreeGuard,
                                          CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.workspaceRepository = workspaceRepository;
        this.workspaceStorageLocator = workspaceStorageLocator;
        this.workspaceGitService = workspaceGitService;
        this.workspacePreparationService = workspacePreparationService;
        this.workspaceWorkTreeGuard = workspaceWorkTreeGuard;
    }

    @Override
    public WorkspaceGitStoreMigrationResult migrateLegacyWorkspaces() {
        int migratedWorkspaceCount = 0;
        int failedWorkspaceCount = 0;
        for (Workspace workspace : workspaceRepository.findAllByStatus(WorkspaceStatus.READY)) {
            Path workTreePath = Paths.get(workspace.getWorkspaceDirectoryPath());
            if (!hasLegacyGitDirectory(workTreePath)) {
                continue;
            }
            boolean migrated = companyContext.callAs(workspace.getCompanyId(), () -> {
                if (workspaceWorkTreeGuard.whileContainerPaused(workspace.getWorkspaceId(), List.of(),
                        () -> migrateLegacyWorkspace(workspace.getWorkspaceId(), workTreePath))) {
                    return true;
                }
                workspacePreparationService.markWorkspacePreparationFailed(workspace.getWorkspaceId());
                return false;
            });
            if (migrated) {
                migratedWorkspaceCount++;
            } else {
                failedWorkspaceCount++;
            }
        }
        if (migratedWorkspaceCount > 0 || failedWorkspaceCount > 0) {
            LOGGER.info("Workspace git store migration: {} migrated, {} failed (failed ones are marked FAILED, files kept)",
                    migratedWorkspaceCount, failedWorkspaceCount);
        }
        return new WorkspaceGitStoreMigrationResult(migratedWorkspaceCount, failedWorkspaceCount);
    }

    @Override
    public int excludeDependencyFoldersInExistingWorkspaces() {
        int updatedCount = 0;
        Map<String, Integer> failuresByReason = new TreeMap<>();
        for (Workspace workspace : workspaceRepository.findAllByStatus(WorkspaceStatus.READY)) {
            try {
                // A start-up job has no session: each workspace's store is found in its own company (O1-B3).
                if (companyContext.callAs(workspace.getCompanyId(), () -> excludeDependencyFolders(workspace))) {
                    updatedCount++;
                }
            } catch (IllegalArgumentException | IllegalStateException excludeFailure) {
                failuresByReason.merge(excludeFailure.getClass().getSimpleName(), 1, Integer::sum);
            }
        }
        if (!failuresByReason.isEmpty()) {
            // Reason categories only (exception types), never paths or git output.
            LOGGER.warn("node_modules exclude: {} workspace(s) updated, failed: {}", updatedCount, failuresByReason);
        }
        return updatedCount;
    }

    /** @return false when the workspace has no git store (nothing to update) */
    private boolean excludeDependencyFolders(Workspace workspace) {
        WorkspaceGitLocation workspaceGitLocation = workspaceStorageLocator.gitLocationOf(
                workspace.getWorkspaceId(), Paths.get(workspace.getWorkspaceDirectoryPath()));
        if (!Files.isDirectory(workspaceGitLocation.gitStorePath(), LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        workspaceGitService.excludeDependencyFolders(workspaceGitLocation);
        return true;
    }

    /** Moves the .git folder to the store and checks it; moves it back on failure. Never deletes. */
    private boolean migrateLegacyWorkspace(String workspaceId, Path workTreePath) {
        Path legacyGitDirectoryPath = workTreePath.resolve(LEGACY_GIT_DIRECTORY_NAME);
        WorkspaceGitLocation workspaceGitLocation;
        try {
            workspaceGitLocation = workspaceStorageLocator.gitLocationOf(workspaceId, workTreePath);
        } catch (IllegalArgumentException invalidWorkspaceId) {
            return false;
        }
        Path gitStorePath = workspaceGitLocation.gitStorePath();
        if (Files.exists(gitStorePath, LinkOption.NOFOLLOW_LINKS)) {
            return false; // never overwrite an existing store
        }
        try {
            Files.createDirectories(gitStorePath.getParent());
            Files.move(legacyGitDirectoryPath, gitStorePath); // a rename on the same disk
        } catch (IOException moveFailure) {
            return false; // nothing was moved
        }
        try {
            workspaceGitService.listChangedFiles(workspaceGitLocation);
            return true;
        } catch (RuntimeException gitStatusFailure) {
            moveBack(gitStorePath, legacyGitDirectoryPath);
            return false;
        }
    }

    private static void moveBack(Path gitStorePath, Path legacyGitDirectoryPath) {
        try {
            Files.move(gitStorePath, legacyGitDirectoryPath);
        } catch (IOException moveBackFailure) {
            // Kept in the store (not deleted); the workspace is FAILED and can be fixed by hand.
            LOGGER.error("Workspace git store migration: could not move one git folder back ({})",
                    moveBackFailure.getClass().getSimpleName());
        }
    }

    private static boolean hasLegacyGitDirectory(Path workTreePath) {
        return Files.isDirectory(workTreePath.resolve(LEGACY_GIT_DIRECTORY_NAME), LinkOption.NOFOLLOW_LINKS);
    }
}
