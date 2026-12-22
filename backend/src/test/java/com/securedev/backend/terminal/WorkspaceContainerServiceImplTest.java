package com.securedev.backend.terminal;

import static org.mockito.ArgumentMatchers.argThat;
import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectMemberRole;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import com.securedev.backend.toolchain.ProjectToolchainService;
import com.securedev.backend.toolchain.WorkspaceToolchainLayout;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Feature I (I.5): "ensure running" reuses, restarts or creates exactly one container per workspace. */
class WorkspaceContainerServiceImplTest {

    private final Long companyId = 1L;

    private static final String WORKSPACE_ID = "ws-cont1234";
    private static final Long USER_ACCOUNT_ID = 7L;
    private static final Long SHARED_PROJECT_ID = 2L;

    @TempDir
    Path temporaryDirectory;

    private final WorkspaceService workspaceService = mock(WorkspaceService.class);
    private final ProjectToolchainService projectToolchainService = mock(ProjectToolchainService.class);
    private final AuditService auditService = mock(AuditService.class);
    private Path toolchainStoreDirectory;
    private final WorkspaceContainerRepository workspaceContainerRepository = mock(WorkspaceContainerRepository.class);
    private final Map<String, WorkspaceContainer> savedWorkspaceContainers = new ConcurrentHashMap<>();
    private final FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime = new FakeWorkspaceContainerRuntime();
    private final java.util.List<String> endedEvents = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    private WorkspaceContainerService workspaceContainerService;

    @BeforeEach
    void setUp() throws IOException {
        Path rootDirectory = temporaryDirectory.toRealPath();
        Path workspaceDirectory = Files.createDirectories(rootDirectory.resolve("workspaces").resolve(WORKSPACE_ID));
        WorkspaceRuntimeProperties workspaceRuntimeProperties = new WorkspaceRuntimeProperties(
                "unix:///var/run/docker.sock", "securedev-base:1", "securedev-base-tauri:1", 1.0, 2_147_483_648L,
                256, Duration.ofMinutes(30), 3, rootDirectory.resolve("workspaces").toString(),
                rootDirectory.resolve("caches").toString(), rootDirectory.resolve("toolchain-store").toString(),
                List.of(rootDirectory.resolve("git-workspace-stores").toString()));
        when(workspaceService.requireWorkspaceAccess(USER_ACCOUNT_ID, WORKSPACE_ID)).thenReturn(
                new WorkspaceAccessContext(WORKSPACE_ID, workspaceDirectory, new ProjectAccessGrant(
                        SHARED_PROJECT_ID, USER_ACCOUNT_ID, ProjectMemberRole.OWNER, null)));
        when(workspaceContainerRepository.findByCompanyIdAndWorkspaceId(any(), anyString()))
                .thenAnswer(invocation -> Optional.ofNullable(savedWorkspaceContainers.get(invocation.<String>getArgument(1))));
        when(workspaceContainerRepository.save(any(WorkspaceContainer.class))).thenAnswer(invocation -> {
            WorkspaceContainer workspaceContainer = invocation.getArgument(0);
            savedWorkspaceContainers.put(workspaceContainer.getWorkspaceId(), workspaceContainer);
            return workspaceContainer;
        });
        toolchainStoreDirectory = rootDirectory.resolve("toolchain-store").resolve("linux-arm64");
        useToolchain(List.of());
        workspaceContainerService = new WorkspaceContainerServiceImpl(workspaceService, projectToolchainService,
                workspaceContainerRepository, new WorkspaceContainerSpecFactoryImpl(workspaceRuntimeProperties, TestCompanies.runtimeFolders(workspaceRuntimeProperties)),
                fakeWorkspaceContainerRuntime, auditService,
                // Packages off here (network "none"); WorkspacePackageNetworkTest covers the workspace networks.
                mock(com.securedev.backend.packages.WorkspacePackageNetworkService.class),
                mock(com.securedev.backend.runtime.WorkspaceCacheStore.class),
                mock(com.securedev.backend.projectservices.WorkspaceServicesRunner.class),
                mock(com.securedev.backend.projectservices.WorkspaceSetupRunner.class),
                mock(org.springframework.transaction.PlatformTransactionManager.class), event -> {
                    if (event instanceof WorkspaceContainerEndedEvent endedEvent) {
                        // What still exists at the moment it is published (previews close BEFORE the container goes).
                        endedEvents.add(endedEvent.workspaceId() + ": " + endedEvent.safeReason() + ", running containers "
                                + fakeWorkspaceContainerRuntime.findWorkspaceContainers(1L, endedEvent.workspaceId()).stream()
                                .filter(com.securedev.backend.runtime.WorkspaceContainerSummary::running).count());
                    }
                },
                new PassThroughWorkTreeGuard(), TestCompanies.fixedContext(companyId));
    }

    /** A rebuilt image (same name, new content id) recreates the container on the next open; the same one is reused. */
    @Test
    void aRebuiltImageRecreatesTheContainerOnTheNextOpen() {
        String firstContainerId = workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID).containerId();
        assertEquals(firstContainerId,
                workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID).containerId(),
                "same image content: reused");

        fakeWorkspaceContainerRuntime.setImageId("securedev-base:1", "sha256:" + "9".repeat(64));
        String secondContainerId = workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID).containerId();

        org.junit.jupiter.api.Assertions.assertNotEquals(firstContainerId, secondContainerId, "rebuilt image: recreated");
        assertTrue(fakeWorkspaceContainerRuntime.findContainer(firstContainerId).isEmpty(), "the old one is removed");
        assertEquals(2, fakeWorkspaceContainerRuntime.createdSpecs().size());
        assertEquals(secondContainerId,
                workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID).containerId());
    }

    /** Feature I4: a replaced, stopped or removed container is announced BEFORE it goes; a reuse or restart is not. */
    @Test
    void aReplacementAStopAndARemovalAreAnnouncedWhileTheOldContainerStillRuns() {
        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID);
        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID);
        assertTrue(endedEvents.isEmpty(), "first start and reuse: nothing ended");

        fakeWorkspaceContainerRuntime.setImageId("securedev-base:1", "sha256:" + "8".repeat(64));
        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID);
        workspaceContainerService.stopWorkspaceContainer(WORKSPACE_ID, "stopped after idle timeout");
        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID); // restart: no event
        workspaceContainerService.removeWorkspaceContainer(WORKSPACE_ID, "removed (workspace deleted)");

        assertEquals(java.util.List.of(
                WORKSPACE_ID + ": workspace container replaced, running containers 1",
                WORKSPACE_ID + ": workspace stopped, running containers 1",
                WORKSPACE_ID + ": workspace container removed, running containers 1"), endedEvents);
    }

    @Test
    void concurrentCallsCreateExactlyOneContainer() throws Exception {
        try (ExecutorService executorService = Executors.newFixedThreadPool(8)) {
            List<Future<RunningWorkspaceContainer>> results = executorService.invokeAll(java.util.Collections.nCopies(8,
                    () -> workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID)));
            String firstContainerId = results.getFirst().get().containerId();
            for (Future<RunningWorkspaceContainer> result : results) {
                assertEquals(firstContainerId, result.get().containerId());
            }
        }
        assertEquals(1, fakeWorkspaceContainerRuntime.createdSpecs().size());
        assertEquals(WorkspaceContainerState.RUNNING, savedWorkspaceContainers.get(WORKSPACE_ID).getState());
    }

    @Test
    void stoppedContainerIsRestartedNotRecreated() {
        String containerId = workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID)
                .containerId();
        fakeWorkspaceContainerRuntime.stopContainer(containerId);

        RunningWorkspaceContainer runningWorkspaceContainer =
                workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID);

        assertEquals(containerId, runningWorkspaceContainer.containerId());
        assertTrue(fakeWorkspaceContainerRuntime.findContainer(containerId).orElseThrow().running());
        assertEquals(1, fakeWorkspaceContainerRuntime.createdSpecs().size());
        assertEquals(SHARED_PROJECT_ID, runningWorkspaceContainer.sharedProjectId());
    }

    @Test
    void lostContainerIsRecreatedAndLeftoversWithTheSameLabelAreRemoved() {
        String containerId = workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID)
                .containerId();
        fakeWorkspaceContainerRuntime.removeContainer(containerId);
        fakeWorkspaceContainerRuntime.addExistingContainer("leftover-1", WORKSPACE_ID, true);
        fakeWorkspaceContainerRuntime.addExistingContainer("other-workspace", "ws-other123", true);

        String recreatedContainerId = workspaceContainerService
                .ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID).containerId();

        assertTrue(fakeWorkspaceContainerRuntime.findContainer("leftover-1").isEmpty(), "leftover removed");
        assertTrue(fakeWorkspaceContainerRuntime.findContainer("other-workspace").isPresent(), "others untouched");
        assertTrue(fakeWorkspaceContainerRuntime.findContainer(recreatedContainerId).orElseThrow().running());
        assertEquals(2, fakeWorkspaceContainerRuntime.createdSpecs().size());
    }

    @Test
    void failedStartGives503RemovesTheContainerAndCanBeRetried() {
        fakeWorkspaceContainerRuntime.failNextStart();

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, refused.getStatusCode());
        assertEquals("The workspace terminal could not be started", refused.getReason());
        assertEquals(WorkspaceContainerState.FAILED, savedWorkspaceContainers.get(WORKSPACE_ID).getState());
        assertNull(savedWorkspaceContainers.get(WORKSPACE_ID).getContainerId());
        assertTrue(fakeWorkspaceContainerRuntime.containersById().isEmpty(), "failed container removed");

        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID);
        assertEquals(WorkspaceContainerState.RUNNING, savedWorkspaceContainers.get(WORKSPACE_ID).getState());
    }

    @Test
    void accessRefusalStopsBeforeDocker() {
        when(workspaceService.requireWorkspaceAccess(USER_ACCOUNT_ID, "ws-notmine1"))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found"));
        when(workspaceService.requireWorkspaceAccess(USER_ACCOUNT_ID, "ws-notready"))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Workspace is not ready"));

        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, "ws-notmine1"))
                .getStatusCode());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, "ws-notready"))
                .getStatusCode());
        assertTrue(fakeWorkspaceContainerRuntime.createdSpecs().isEmpty());
    }

    private void useToolchain(List<String> containerBinDirectories) {
        when(projectToolchainService.requireReadyWorkspaceToolchain(SHARED_PROJECT_ID))
                .thenReturn(new WorkspaceToolchainLayout(toolchainStoreDirectory, containerBinDirectories, false));
    }

    @Test
    void toolchainNotReadyGives409BeforeDocker() {
        when(projectToolchainService.requireReadyWorkspaceToolchain(SHARED_PROJECT_ID))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Toolchain not ready"));

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID));

        assertEquals(HttpStatus.CONFLICT, refused.getStatusCode());
        assertEquals("Toolchain not ready", refused.getReason());
        assertTrue(fakeWorkspaceContainerRuntime.createdSpecs().isEmpty());
    }

    @Test
    void changedToolchainRecreatesTheContainerWithTheNewPath() {
        String firstContainerId = workspaceContainerService
                .ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID).containerId();
        useToolchain(List.of("/opt/securedev/toolchains/node/22.24.0/bin"));

        String secondContainerId = workspaceContainerService
                .ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID).containerId();

        assertTrue(fakeWorkspaceContainerRuntime.findContainer(firstContainerId).isEmpty(), "old container removed");
        assertTrue(fakeWorkspaceContainerRuntime.createdSpecs().getLast().environment().stream()
                .anyMatch(variable -> variable.startsWith("PATH=/opt/securedev/toolchains/node/22.24.0/bin:")));
        assertEquals(secondContainerId, savedWorkspaceContainers.get(WORKSPACE_ID).getContainerId());
    }

    @Test
    void startsAreAuditedOnceAndStopAndRemoveAreAudited() {
        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID);
        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID); // reuse: no event
        verify(auditService, times(1)).recordAuditEvent(AuditEventType.WORKSPACE_CONTAINER_STARTED, USER_ACCOUNT_ID,
                SHARED_PROJECT_ID, WORKSPACE_ID + " (securedev-base:1)");

        workspaceContainerService.stopWorkspaceContainer(WORKSPACE_ID, "stopped after idle timeout");
        assertEquals(WorkspaceContainerState.STOPPED, savedWorkspaceContainers.get(WORKSPACE_ID).getState());
        verify(auditService).recordAuditEvent(AuditEventType.WORKSPACE_CONTAINER_STOPPED, null, SHARED_PROJECT_ID,
                WORKSPACE_ID + ": stopped after idle timeout");

        workspaceContainerService.removeWorkspaceContainer(WORKSPACE_ID, "removed (workspace deleted)");
        assertTrue(fakeWorkspaceContainerRuntime.containersById().isEmpty());
        verify(workspaceContainerRepository).delete(argThat(row -> row.getWorkspaceId().equals(WORKSPACE_ID)));
    }

    @Test
    void containerRemovedOutsideSecureDevIsAuditedAndForgotten() {
        String containerId = workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID)
                .containerId();
        fakeWorkspaceContainerRuntime.removeContainer(containerId); // like "docker rm -f" by someone else
        when(workspaceContainerRepository.findAllByContainerIdIsNotNull()).thenAnswer(invocation -> List.copyOf(savedWorkspaceContainers.values()));

        assertEquals(1, workspaceContainerService.forgetContainersRemovedOutsideSecureDev());
        assertEquals(0, workspaceContainerService.forgetContainersRemovedOutsideSecureDev(), "recorded once");

        verify(auditService, times(1)).recordAuditEvent(AuditEventType.WORKSPACE_CONTAINER_STOPPED, null,
                SHARED_PROJECT_ID, WORKSPACE_ID + ": removed outside SecureDev");
        assertNull(savedWorkspaceContainers.get(WORKSPACE_ID).getContainerId());
        assertEquals(WorkspaceContainerState.STOPPED, savedWorkspaceContainers.get(WORKSPACE_ID).getState());
        // The next terminal gets a fresh container.
        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID);
        assertEquals(2, fakeWorkspaceContainerRuntime.createdSpecs().size());
    }

    @Test
    void ensureRunningAlsoRecordsAContainerRemovedOutsideSecureDev() {
        String containerId = workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID)
                .containerId();
        fakeWorkspaceContainerRuntime.removeContainer(containerId);

        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID);

        verify(auditService).recordAuditEvent(AuditEventType.WORKSPACE_CONTAINER_STOPPED, null,
                SHARED_PROJECT_ID, WORKSPACE_ID + ": removed outside SecureDev");
    }

    @Test
    void orphanRemovalSkipsLiveWorkspacesAndInstallers() {
        when(workspaceService.existsWorkspace("ws-live1234")).thenReturn(true);
        when(workspaceService.existsWorkspace("ws-gone1234")).thenReturn(false);
        fakeWorkspaceContainerRuntime.addExistingContainer("live", "ws-live1234", companyId, true);
        fakeWorkspaceContainerRuntime.addExistingContainer("orphan", "ws-gone1234", companyId, true);
        fakeWorkspaceContainerRuntime.addExistingContainer("installer", null, true);
        // Feature O1: a workspace container without the company label is from before O: replaced on next use.
        fakeWorkspaceContainerRuntime.addExistingContainer("before-o", "ws-live1234", null, true);

        assertEquals(2, workspaceContainerService.removeOrphanedWorkspaceContainers());

        assertEquals(java.util.Set.of("live", "installer"), fakeWorkspaceContainerRuntime.containersById().keySet());
    }

    @Test
    void containerGetsThisArchitecturesToolchainStore() {
        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID);

        assertTrue(fakeWorkspaceContainerRuntime.createdSpecs().getFirst().mounts().stream().anyMatch(mount ->
                mount.containerPath().equals("/opt/securedev/toolchains")
                        && mount.readOnly()
                        && mount.hostPath().getFileName().toString().equals("linux-arm64")));
    }
}
