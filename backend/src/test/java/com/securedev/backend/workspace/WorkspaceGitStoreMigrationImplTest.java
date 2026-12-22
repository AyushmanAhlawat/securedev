package com.securedev.backend.workspace;

import com.securedev.backend.company.CompanyFolders;
import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.git.GitChangeType;
import com.securedev.backend.git.GitChangedFile;
import com.securedev.backend.git.GitPerformanceProperties;
import com.securedev.backend.git.LocalGitTestRepository;
import com.securedev.backend.git.WorkspaceGitLocation;
import com.securedev.backend.git.WorkspaceGitService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Real git in temp folders; the repository and the FAILED marker are mocked. */
class WorkspaceGitStoreMigrationImplTest {

    private final Long companyId = 1L;

    @TempDir
    Path temporaryDirectory;

    private final WorkspaceRepository workspaceRepository = mock(WorkspaceRepository.class);
    private final WorkspacePreparationService workspacePreparationService = mock(WorkspacePreparationService.class);
    private final WorkspaceGitService workspaceGitService =
            LocalGitTestRepository.workspaceGitServiceForRemote("file:///unused/");

    private LocalGitTestRepository remoteRepository;
    private WorkspaceStorageLocator workspaceStorageLocator;
    private WorkspaceGitStoreMigration workspaceGitStoreMigration;

    @BeforeEach
    void createRemoteAndMigration() throws IOException {
        remoteRepository = new LocalGitTestRepository(temporaryDirectory.resolve("remote"), "acme/demo-repo",
                temporaryDirectory.resolve("author-work-tree"));
        workspaceStorageLocator = new WorkspaceStorageLocatorImpl(TestCompanies.mappedFolders(java.util.Map.of(
                CompanyFolders.GIT_WORKSPACE_STORES, java.nio.file.Path.of(temporaryDirectory.resolve("git-workspace-stores").toString()),
                CompanyFolders.WORKSPACES, java.nio.file.Path.of(temporaryDirectory.resolve("workspaces").toString()))));
        workspaceGitStoreMigration = new WorkspaceGitStoreMigrationImpl(
                workspaceRepository, workspaceStorageLocator, workspaceGitService, workspacePreparationService,
                new com.securedev.backend.terminal.PassThroughWorkTreeGuard(), TestCompanies.fixedContext(companyId));
    }

    @Test
    void legacyWorkspaceIsMovedToTheStoreAndKeepsUncommittedWork() throws IOException {
        Path workTreePath = createLegacyWorkspace("ws-legacy1");
        Files.writeString(workTreePath.resolve("README.md"), "uncommitted work\n");
        Workspace workspace = readyWorkspace("ws-legacy1", workTreePath); // built before the stubbing below
        when(workspaceRepository.findAllByStatus(WorkspaceStatus.READY)).thenReturn(List.of(workspace));

        WorkspaceGitStoreMigration.WorkspaceGitStoreMigrationResult migrationResult =
                workspaceGitStoreMigration.migrateLegacyWorkspaces();

        assertEquals(1, migrationResult.migratedWorkspaceCount());
        assertEquals(0, migrationResult.failedWorkspaceCount());
        assertFalse(Files.exists(workTreePath.resolve(".git"), LinkOption.NOFOLLOW_LINKS), "no .git left");
        WorkspaceGitLocation workspaceGitLocation = workspaceStorageLocator.gitLocationOf("ws-legacy1", workTreePath);
        assertTrue(Files.isDirectory(workspaceGitLocation.gitStorePath()));
        assertEquals("uncommitted work\n", Files.readString(workTreePath.resolve("README.md")));
        assertEquals(List.of(new GitChangedFile("README.md", null, GitChangeType.MODIFIED)),
                workspaceGitService.listChangedFiles(workspaceGitLocation));
        verify(workspacePreparationService, never()).markWorkspacePreparationFailed("ws-legacy1");

        // A second run finds nothing to do.
        assertEquals(0, workspaceGitStoreMigration.migrateLegacyWorkspaces().migratedWorkspaceCount());
    }

    @Test
    void brokenLegacyGitFolderIsMovedBackAndTheWorkspaceMarkedFailed() throws IOException {
        Path workTreePath = temporaryDirectory.resolve("workspaces").resolve("ws-broken1");
        Files.createDirectories(workTreePath.resolve(".git"));
        Files.writeString(workTreePath.resolve(".git/HEAD"), "not a git repository\n");
        Files.writeString(workTreePath.resolve("notes.txt"), "keep me\n");
        Workspace workspace = readyWorkspace("ws-broken1", workTreePath); // built before the stubbing below
        when(workspaceRepository.findAllByStatus(WorkspaceStatus.READY)).thenReturn(List.of(workspace));

        WorkspaceGitStoreMigration.WorkspaceGitStoreMigrationResult migrationResult =
                workspaceGitStoreMigration.migrateLegacyWorkspaces();

        assertEquals(0, migrationResult.migratedWorkspaceCount());
        assertEquals(1, migrationResult.failedWorkspaceCount());
        verify(workspacePreparationService).markWorkspacePreparationFailed("ws-broken1");
        assertEquals("not a git repository\n", Files.readString(workTreePath.resolve(".git/HEAD")), "moved back");
        assertEquals("keep me\n", Files.readString(workTreePath.resolve("notes.txt")), "files intact");
        assertFalse(Files.exists(workspaceStorageLocator.gitStorePathOf("ws-broken1")));
    }

    @Test
    void existingStoreIsNeverOverwritten() throws IOException {
        Path workTreePath = createLegacyWorkspace("ws-taken1");
        Path gitStorePath = workspaceStorageLocator.gitStorePathOf("ws-taken1");
        Files.createDirectories(gitStorePath);
        Files.writeString(gitStorePath.resolve("marker"), "already here\n");
        Workspace workspace = readyWorkspace("ws-taken1", workTreePath); // built before the stubbing below
        when(workspaceRepository.findAllByStatus(WorkspaceStatus.READY)).thenReturn(List.of(workspace));

        assertEquals(1, workspaceGitStoreMigration.migrateLegacyWorkspaces().failedWorkspaceCount());

        assertTrue(Files.isDirectory(workTreePath.resolve(".git")), "legacy .git untouched");
        assertEquals("already here\n", Files.readString(gitStorePath.resolve("marker")));
        verify(workspacePreparationService).markWorkspacePreparationFailed("ws-taken1");
    }

    /** A workspace from before Feature H: a normal clone with its .git folder inside the work tree. */
    private Path createLegacyWorkspace(String workspaceId) throws IOException {
        Path workTreePath = temporaryDirectory.resolve("workspaces").resolve(workspaceId);
        LocalGitTestRepository.runGit(null, "clone", "-q", remoteRepository.bareRepositoryPath().toString(),
                workTreePath.toString());
        return workTreePath;
    }

    private Workspace readyWorkspace(String workspaceId, Path workTreePath) {
        com.securedev.backend.project.SharedProject sharedProject =
                org.mockito.Mockito.mock(com.securedev.backend.project.SharedProject.class);
        org.mockito.Mockito.when(sharedProject.getCompanyId()).thenReturn(companyId);
        Workspace workspace = new Workspace(workspaceId, sharedProject, null, workTreePath.toString());
        workspace.setStatus(WorkspaceStatus.READY);
        return workspace;
    }
}
