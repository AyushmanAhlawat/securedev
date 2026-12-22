package com.securedev.backend.terminal;

import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.workspace.WorkspaceStorageLocator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Feature C2 (G3): pause around host git work, link checks, always continue, start-up recovery. */
class WorkspaceWorkTreeGuardImplTest {

    private final Long companyId = 1L;

    private static final String WORKSPACE_ID = "ws-guard1";
    private static final String CONTAINER_ID = "c".repeat(64);

    @TempDir
    Path temporaryDirectory;

    private Path workTree;
    private FakeWorkspaceContainerRuntime runtime;
    private WorkspaceContainerRepository workspaceContainerRepository;
    private WorkspaceWorkTreeGuardImpl guard;

    @BeforeEach
    void runningWorkspaceContainer() throws Exception {
        workTree = Files.createDirectories(temporaryDirectory.toRealPath().resolve("work"));
        runtime = new FakeWorkspaceContainerRuntime();
        runtime.addExistingContainer(CONTAINER_ID, WORKSPACE_ID, true);
        WorkspaceContainer workspaceContainer = new WorkspaceContainer(companyId, WORKSPACE_ID, 1L);
        workspaceContainer.markRunning(CONTAINER_ID, "fingerprint", Instant.now());
        workspaceContainerRepository = mock(WorkspaceContainerRepository.class);
        when(workspaceContainerRepository.findByCompanyIdAndWorkspaceId(companyId, WORKSPACE_ID)).thenReturn(Optional.of(workspaceContainer));
        WorkspaceStorageLocator workspaceStorageLocator = mock(WorkspaceStorageLocator.class);
        when(workspaceStorageLocator.workTreePathOf(WORKSPACE_ID)).thenReturn(workTree);
        guard = new WorkspaceWorkTreeGuardImpl(workspaceContainerRepository, runtime, workspaceStorageLocator, TestCompanies.fixedContext(companyId));
    }

    @Test
    void gitRunsWhileTheContainerIsPausedAndItAlwaysContinues() {
        AtomicBoolean pausedDuringWork = new AtomicBoolean();
        String result = guard.whileContainerPaused(WORKSPACE_ID, List.of("src/App.java"), () -> {
            pausedDuringWork.set(runtime.isPaused(CONTAINER_ID));
            return "done";
        });

        assertEquals("done", result);
        assertTrue(pausedDuringWork.get());
        assertEquals(List.of("pause " + CONTAINER_ID, "unpause " + CONTAINER_ID), runtime.pauseEvents());

        assertThrows(IllegalStateException.class, () -> guard.whileContainerPaused(WORKSPACE_ID, List.of(), () -> {
            throw new IllegalStateException("git failed");
        }));
        assertFalse(runtime.isPaused(CONTAINER_ID), "continues after a failure too");
    }

    @Test
    void aLinkedFolderIs400AndGitNeverRuns() throws Exception {
        Path outside = Files.createDirectories(temporaryDirectory.resolve("outside"));
        Files.createSymbolicLink(workTree.resolve("src"), outside);
        Files.createDirectories(workTree.resolve("real"));
        Files.createSymbolicLink(workTree.resolve("real/linked"), outside);
        AtomicBoolean ran = new AtomicBoolean();

        for (List<String> paths : List.of(List.of("src/App.java"), List.of("ok.txt", "real/linked/x/y.txt"),
                List.of("real/linked/"))) {
            ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                    () -> guard.whileContainerPaused(WORKSPACE_ID, paths, () -> ran.getAndSet(true)));
            assertEquals(400, refused.getStatusCode().value());
            assertEquals(WorkspaceWorkTreeGuard.LINK_IN_PATH_MESSAGE, refused.getReason());
        }
        assertFalse(ran.get());
        assertFalse(runtime.isPaused(CONTAINER_ID));
        // The last name may itself be a (tracked) link; a missing folder is fine (git creates real ones).
        assertTrue(guard.whileContainerPaused(WORKSPACE_ID, List.of("real/linked", "new/folder/file.txt"), () -> true));
    }

    @Test
    void noContainerOrAStoppedOneIsNotPaused() {
        when(workspaceContainerRepository.findByCompanyIdAndWorkspaceId(companyId, WORKSPACE_ID)).thenReturn(Optional.empty());
        assertTrue(guard.whileContainerPaused(WORKSPACE_ID, List.of(), () -> true));

        WorkspaceContainer stopped = new WorkspaceContainer(companyId, WORKSPACE_ID, 1L);
        stopped.markRunning("d".repeat(64), "fingerprint", Instant.now());
        runtime.addExistingContainer("d".repeat(64), WORKSPACE_ID, false);
        when(workspaceContainerRepository.findByCompanyIdAndWorkspaceId(companyId, WORKSPACE_ID)).thenReturn(Optional.of(stopped));
        assertTrue(guard.whileContainerPaused(WORKSPACE_ID, List.of(), () -> true));

        assertEquals(List.of(), runtime.pauseEvents());
    }

    @Test
    void dockerFailingMeansNoGitWork() {
        FakeWorkspaceContainerRuntime failingRuntime = new FakeWorkspaceContainerRuntime() {
            @Override
            public void pauseContainer(String containerId) {
                throw new WorkspaceContainerRuntimeException("Docker call failed: pause container");
            }
        };
        failingRuntime.addExistingContainer(CONTAINER_ID, WORKSPACE_ID, true);
        WorkspaceWorkTreeGuardImpl failingGuard = new WorkspaceWorkTreeGuardImpl(workspaceContainerRepository,
                failingRuntime, mock(WorkspaceStorageLocator.class), TestCompanies.fixedContext(companyId));
        AtomicBoolean ran = new AtomicBoolean();

        ResponseStatusException busy = assertThrows(ResponseStatusException.class,
                () -> failingGuard.whileContainerPaused(WORKSPACE_ID, List.of(), () -> ran.getAndSet(true)));

        assertEquals(503, busy.getStatusCode().value());
        assertFalse(ran.get());
    }

    @Test
    void containersStillPausedAfterARestartContinue() {
        runtime.pauseContainer(CONTAINER_ID);

        guard.continuePausedContainersAfterRestart();

        assertFalse(runtime.isPaused(CONTAINER_ID));
    }
}
