package com.securedev.backend.workspace;

import com.securedev.backend.company.Company;
import com.securedev.backend.company.CompanyRepository;
import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.git.GitPerformanceProperties;
import com.securedev.backend.projectservices.ProjectServicesProperties;
import com.securedev.backend.projectservices.WorkspaceServicesRunner;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import com.securedev.backend.terminal.WorkspaceContainerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.PlatformTransactionManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Feature O1: the one-time move of the old folders into data/&lt;companyId&gt;/… is safe to run again, finishes an
 * interrupted run, and stops start-up (moving nothing) when it finds an entry in both places.
 */
class WorkspaceFolderMigrationImplTest {

    private static final Long COMPANY_ID = 4L;

    @TempDir
    Path root;

    private final WorkspaceRepository workspaceRepository = mock(WorkspaceRepository.class);
    private final WorkspaceContainerService workspaceContainerService = mock(WorkspaceContainerService.class);
    private final WorkspaceServicesRunner workspaceServicesRunner = mock(WorkspaceServicesRunner.class);
    private Workspace workspace;
    private WorkspaceFolderMigrationImpl migration;

    @BeforeEach
    void legacyFolders() throws IOException {
        for (String legacyFolder : List.of("workspaces/ws-a", "git-workspace-stores/ws-a.git", "git-mirrors/1.git",
                "workspace-caches/ws-a", "service-data/ws-a/db")) {
            Files.createDirectories(root.resolve(legacyFolder));
        }
        Files.writeString(root.resolve("workspaces/ws-a/App.java"), "app");
        Files.writeString(root.resolve("workspaces/.DS_Store"), "finder");
        Company company = mock(Company.class);
        when(company.getCompanyId()).thenReturn(COMPANY_ID);
        CompanyRepository companyRepository = mock(CompanyRepository.class);
        when(companyRepository.findBySlug("dm-infotech")).thenReturn(Optional.of(company));
        workspace = mock(Workspace.class);
        when(workspace.getWorkspaceId()).thenReturn("ws-a");
        when(workspace.getWorkspaceDirectoryPath()).thenReturn(root.resolve("workspaces/ws-a").toString());
        when(workspaceRepository.findAllByCompanyId(COMPANY_ID)).thenReturn(List.of(workspace));

        migration = new WorkspaceFolderMigrationImpl(true,
                new GitPerformanceProperties(root.resolve("git-mirrors").toString(), Duration.ofMinutes(5), 1, 1,
                        root.resolve("git-workspace-stores").toString(), root.resolve("workspaces").toString()),
                new WorkspaceRuntimeProperties("unix:///var/run/docker.sock", "b", "t", 1.0, 1L, 1,
                        Duration.ofMinutes(30), 3, root.resolve("workspaces").toString(),
                        root.resolve("workspace-caches").toString(), root.resolve("toolchain-store").toString(),
                        List.of()),
                new ProjectServicesProperties(Map.of(), 4, 50, 20, 10, Duration.ofMinutes(15), 262_144,
                        root.resolve("service-data").toString(), 1.0, 1L, 1, false, false),
                companyRepository, workspaceRepository, TestCompanies.folders(root.resolve("data"), COMPANY_ID),
                TestCompanies.fixedContext(COMPANY_ID), workspaceContainerService, workspaceServicesRunner,
                mock(PlatformTransactionManager.class));
    }

    @Test
    void movesEverythingOnceAndASecondRunChangesNothing() {
        assertEquals(5, migration.moveLegacyFoldersIntoCompanyFolder());

        Path company = root.resolve("data/4");
        assertEquals("app", read(company.resolve("workspaces/ws-a/App.java")));
        for (String moved : List.of("git-workspace-stores/ws-a.git", "git-mirrors/1.git", "workspace-caches/ws-a",
                "service-data/ws-a/db")) {
            assertTrue(Files.isDirectory(company.resolve(moved)), moved);
        }
        assertFalse(Files.exists(root.resolve("workspaces/ws-a")));
        assertTrue(Files.exists(root.resolve("workspaces/.DS_Store")), "Finder files stay");
        verify(workspace).moveWorkTreeTo(company.resolve("workspaces/ws-a").toString());
        verify(workspaceContainerService).removeWorkspaceContainer("ws-a", WorkspaceFolderMigrationImpl.MOVED_REASON);

        when(workspace.getWorkspaceDirectoryPath()).thenReturn(company.resolve("workspaces/ws-a").toString());
        assertEquals(0, migration.moveLegacyFoldersIntoCompanyFolder());
        verify(workspaceContainerService, times(1)).removeWorkspaceContainer(anyString(), anyString());
        verify(workspace, times(1)).moveWorkTreeTo(anyString());
    }

    @Test
    void anInterruptedRunIsFinishedAndTheRowRepaired() throws IOException {
        // The work tree was moved before the stop; the row still names the old root.
        Files.createDirectories(root.resolve("data/4/workspaces"));
        Files.move(root.resolve("workspaces/ws-a"), root.resolve("data/4/workspaces/ws-a"));

        assertEquals(4, migration.moveLegacyFoldersIntoCompanyFolder());

        assertTrue(Files.isDirectory(root.resolve("data/4/git-mirrors/1.git")));
        verify(workspace).moveWorkTreeTo(root.resolve("data/4/workspaces/ws-a").toString());
    }

    @Test
    void anEntryInBothPlacesStopsStartUpAndMovesNothing() throws IOException {
        Files.createDirectories(root.resolve("data/4/git-mirrors/1.git"));

        IllegalStateException halfMoved = assertThrows(IllegalStateException.class,
                migration::moveLegacyFoldersIntoCompanyFolder);

        assertTrue(halfMoved.getMessage().contains("git-mirrors/1.git exists both at the old root"));
        assertTrue(Files.isDirectory(root.resolve("workspaces/ws-a")), "nothing moved");
        assertFalse(Files.exists(root.resolve("data/4/workspaces")));
        verify(workspaceContainerService, never()).removeWorkspaceContainer(anyString(), anyString());
        verify(workspace, never()).moveWorkTreeTo(anyString());
    }

    private static String read(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException readFailure) {
            throw new AssertionError(readFailure);
        }
    }
}
