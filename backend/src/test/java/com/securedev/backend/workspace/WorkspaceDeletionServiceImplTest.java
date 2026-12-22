package com.securedev.backend.workspace;

import com.securedev.backend.company.CompanyFolders;
import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.git.GitPerformanceProperties;
import com.securedev.backend.project.SharedProject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit test: no transaction is active, so the folders are deleted right away. */
class WorkspaceDeletionServiceImplTest {

    private final Long companyId = 1L;

    private static final Long SHARED_PROJECT_ID = 5L;
    private static final Long OWNER_USER_ACCOUNT_ID = 1L;

    @TempDir
    Path temporaryDirectory;

    private final WorkspaceRepository workspaceRepository = mock(WorkspaceRepository.class);
    private final AuditService auditService = mock(AuditService.class);
    private WorkspaceStorageLocator workspaceStorageLocator;
    private WorkspaceDeletionService workspaceDeletionService;

    @BeforeEach
    void createService() {
        workspaceStorageLocator = new WorkspaceStorageLocatorImpl(TestCompanies.mappedFolders(java.util.Map.of(
                CompanyFolders.GIT_WORKSPACE_STORES, java.nio.file.Path.of(temporaryDirectory.resolve("git-workspace-stores").toString()),
                CompanyFolders.WORKSPACES, java.nio.file.Path.of(temporaryDirectory.resolve("workspaces").toString()))));
        workspaceDeletionService = new WorkspaceDeletionServiceImpl(
                workspaceRepository, workspaceStorageLocator, auditService, applicationEventPublisher, TestCompanies.fixedContext(companyId));
    }

    private final org.springframework.context.ApplicationEventPublisher applicationEventPublisher =
            org.mockito.Mockito.mock(org.springframework.context.ApplicationEventPublisher.class);

    @Test
    void deletesWorkTreeGitStoreAndRowAndAuditsIt() throws IOException {
        Path workTreePath = createFolderWithFile(workspaceStorageLocator.workTreePathOf("ws-delete1"));
        Path gitStorePath = createFolderWithFile(workspaceStorageLocator.gitStorePathOf("ws-delete1"));
        Path otherWorkTreePath = createFolderWithFile(workspaceStorageLocator.workTreePathOf("ws-keep1"));
        Workspace workspace = workspaceWithPath("ws-delete1", workTreePath);
        when(workspaceRepository.findByCompanyIdAndWorkspaceId(companyId, "ws-delete1")).thenReturn(Optional.of(workspace));

        workspaceDeletionService.deleteWorkspace("ws-delete1", OWNER_USER_ACCOUNT_ID);

        assertFalse(Files.exists(workTreePath));
        assertFalse(Files.exists(gitStorePath));
        assertTrue(Files.exists(otherWorkTreePath.resolve("file.txt")), "other workspaces are untouched");
        verify(workspaceRepository).delete(workspace);
        verify(auditService).recordAuditEvent(AuditEventType.WORKSPACE_DELETED, OWNER_USER_ACCOUNT_ID,
                SHARED_PROJECT_ID, "ws-delete1");
        verify(applicationEventPublisher).publishEvent(new WorkspaceDeletedEvent("ws-delete1", SHARED_PROJECT_ID));
    }

    @Test
    void refusesAFolderOutsideTheWorkspaceRoot() throws IOException {
        Path outsidePath = createFolderWithFile(temporaryDirectory.resolve("elsewhere").resolve("ws-outside1"));
        Workspace workspace = workspaceWithPath("ws-outside1", outsidePath);
        when(workspaceRepository.findByCompanyIdAndWorkspaceId(companyId, "ws-outside1")).thenReturn(Optional.of(workspace));

        assertThrows(IllegalStateException.class,
                () -> workspaceDeletionService.deleteWorkspace("ws-outside1", OWNER_USER_ACCOUNT_ID));

        assertTrue(Files.exists(outsidePath.resolve("file.txt")), "nothing deleted");
        verify(workspaceRepository, never()).delete(any());
        verify(auditService, never()).recordAuditEvent(any(), anyLong(), anyLong(), anyString());
    }

    @Test
    void refusesASymlinkThatPointsOutsideTheWorkspaceRoot() throws IOException {
        Path outsidePath = createFolderWithFile(temporaryDirectory.resolve("elsewhere").resolve("target"));
        Path symlinkPath = workspaceStorageLocator.workTreePathOf("ws-symlink1");
        Files.createDirectories(symlinkPath.getParent());
        Files.createSymbolicLink(symlinkPath, outsidePath);
        Workspace workspace = workspaceWithPath("ws-symlink1", symlinkPath);
        when(workspaceRepository.findByCompanyIdAndWorkspaceId(companyId, "ws-symlink1")).thenReturn(Optional.of(workspace));

        assertThrows(IllegalStateException.class,
                () -> workspaceDeletionService.deleteWorkspace("ws-symlink1", OWNER_USER_ACCOUNT_ID));

        assertTrue(Files.exists(outsidePath.resolve("file.txt")), "symlink target untouched");
        verify(workspaceRepository, never()).delete(any());
    }

    @Test
    void refusesTheRootFolderItself() {
        Path workspaceRootPath = workspaceStorageLocator.workTreePathOf("ws-root1").getParent();
        Workspace workspace = workspaceWithPath("ws-root1", workspaceRootPath);
        when(workspaceRepository.findByCompanyIdAndWorkspaceId(companyId, "ws-root1")).thenReturn(Optional.of(workspace));

        assertThrows(IllegalStateException.class,
                () -> workspaceDeletionService.deleteWorkspace("ws-root1", OWNER_USER_ACCOUNT_ID));
        verify(workspaceRepository, never()).delete(any());
    }

    private static Path createFolderWithFile(Path folderPath) throws IOException {
        Files.createDirectories(folderPath);
        Files.writeString(folderPath.resolve("file.txt"), "data\n");
        return folderPath;
    }

    private static Workspace workspaceWithPath(String workspaceId, Path workTreePath) {
        SharedProject sharedProject = mock(SharedProject.class);
        when(sharedProject.getSharedProjectId()).thenReturn(SHARED_PROJECT_ID);
        return new Workspace(workspaceId, sharedProject, null, workTreePath.toString());
    }
}
