package com.securedev.backend.toolchain;

import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpec;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Feature I (M.4): installs run in the installer container (fake Docker here), once per version even under
 * concurrency, never mount a workspace or repo, and a failure is never READY.
 */
class ToolchainInstallServiceImplTest {

    private static final Long OWNER_USER_ACCOUNT_ID = 1L;
    private static final Long SHARED_PROJECT_ID = 2L;

    @TempDir
    Path temporaryDirectory;

    private final FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime = new FakeWorkspaceContainerRuntime();
    private final AuditService auditService = mock(AuditService.class);
    private final ToolchainInstallRepository toolchainInstallRepository = mock(ToolchainInstallRepository.class);
    private final Map<Long, ToolchainInstall> savedInstalls = new ConcurrentHashMap<>();
    private final AtomicLong nextInstallId = new AtomicLong();
    private final ExecutorService installExecutor = Executors.newFixedThreadPool(2);
    private Path storeRoot;
    private Path workspaceRoot;
    private ToolchainStoreLocator toolchainStoreLocator;
    private ToolchainInstallService toolchainInstallService;

    @BeforeEach
    void setUp() throws IOException {
        Path rootDirectory = temporaryDirectory.toRealPath();
        storeRoot = Files.createDirectories(rootDirectory.resolve("toolchain-store"));
        workspaceRoot = Files.createDirectories(rootDirectory.resolve("workspaces"));
        ToolchainProperties toolchainProperties = new ToolchainProperties(storeRoot.toString(), "securedev-installer:1",
                Map.of("node", List.of("22"), "rust", List.of("stable")), Duration.ofDays(30), 2, 20, Duration.ofMinutes(1), false);
        WorkspaceRuntimeProperties workspaceRuntimeProperties = new WorkspaceRuntimeProperties(
                "unix:///var/run/docker.sock", "securedev-base:1", "securedev-base-tauri:1", 1.0, 2_147_483_648L, 256,
                Duration.ofMinutes(30), 3, workspaceRoot.toString(), rootDirectory.resolve("caches").toString(),
                storeRoot.toString(), List.of(rootDirectory.resolve("git-workspace-stores").toString()));
        toolchainStoreLocator = new ToolchainStoreLocatorImpl(toolchainProperties, fakeWorkspaceContainerRuntime);
        MiseInstallerRunner miseInstallerRunner = new MiseInstallerRunnerImpl(
                new WorkspaceContainerSpecFactoryImpl(workspaceRuntimeProperties, TestCompanies.runtimeFolders(workspaceRuntimeProperties)), fakeWorkspaceContainerRuntime,
                toolchainProperties, new PinnedToolchainsImpl());
        stubInMemoryRepository();
        toolchainInstallService = new ToolchainInstallServiceImpl(toolchainInstallRepository, toolchainStoreLocator,
                miseInstallerRunner, auditService, installExecutor::execute, toolchainProperties);
    }

    @AfterEach
    void stopExecutor() {
        installExecutor.shutdownNow();
    }

    private void stubInMemoryRepository() {
        when(toolchainInstallRepository.save(any(ToolchainInstall.class))).thenAnswer(invocation -> {
            ToolchainInstall toolchainInstall = invocation.getArgument(0);
            if (toolchainInstall.getToolchainInstallId() == null) {
                ReflectionTestUtils.setField(toolchainInstall, "toolchainInstallId", nextInstallId.incrementAndGet());
            }
            savedInstalls.put(toolchainInstall.getToolchainInstallId(), toolchainInstall);
            return toolchainInstall;
        });
        when(toolchainInstallRepository.findById(anyLong()))
                .thenAnswer(invocation -> Optional.ofNullable(savedInstalls.get(invocation.<Long>getArgument(0))));
        when(toolchainInstallRepository.findByToolNameAndToolVersionAndArchitecture(anyString(), anyString(), anyString()))
                .thenAnswer(invocation -> savedInstalls.values().stream()
                        .filter(toolchainInstall -> toolchainInstall.getToolName().equals(invocation.getArgument(0))
                                && toolchainInstall.getToolVersion().equals(invocation.getArgument(1))
                                && toolchainInstall.getArchitecture().equals(invocation.getArgument(2)))
                        .findFirst());
    }

    private ToolchainInstallState requestNodeInstall() {
        return toolchainInstallService.requestToolchainInstall("node", "22.24.0", OWNER_USER_ACCOUNT_ID, SHARED_PROJECT_ID);
    }

    private ToolchainInstall awaitFinishedNodeInstall() throws InterruptedException {
        for (int attempt = 0; attempt < 200; attempt++) {
            Optional<ToolchainInstall> nodeInstall = toolchainInstallService.findToolchainInstall("node", "22.24.0");
            if (nodeInstall.isPresent() && (nodeInstall.get().getState() == ToolchainInstallState.READY
                    || nodeInstall.get().getState() == ToolchainInstallState.FAILED)) {
                return nodeInstall.get();
            }
            Thread.sleep(25);
        }
        throw new AssertionError("install did not finish");
    }

    @Test
    void concurrentRequestsInstallOnceAndTheResultIsReady() throws Exception {
        List<Future<ToolchainInstallState>> requestResults = new ArrayList<>();
        try (ExecutorService callers = Executors.newFixedThreadPool(8)) {
            for (int caller = 0; caller < 8; caller++) {
                requestResults.add(callers.submit(this::requestNodeInstall));
            }
            for (Future<ToolchainInstallState> requestResult : requestResults) {
                assertNotEquals(ToolchainInstallState.FAILED, requestResult.get());
            }
        }
        ToolchainInstall nodeInstall = awaitFinishedNodeInstall();

        assertEquals(ToolchainInstallState.READY, nodeInstall.getState());
        assertEquals(1, fakeWorkspaceContainerRuntime.oneShotSpecs().size(), "mise install ran once");
        assertEquals("bin", nodeInstall.getBinRelativePath());
        assertTrue(nodeInstall.getSizeBytes() > 0);
        assertTrue(nodeInstall.getManifestSha256().matches("[0-9a-f]{64}"));
        assertTrue(Files.isRegularFile(storeRoot.resolve("linux-arm64/node/22.24.0/bin/node")));
        assertStagingIsEmpty();
        verify(auditService, times(1)).recordAuditEvent(eq(AuditEventType.TOOLCHAIN_INSTALLED),
                eq(OWNER_USER_ACCOUNT_ID), eq(SHARED_PROJECT_ID), startsWith("node@22.24.0 linux-arm64"));

        assertEquals(ToolchainInstallState.READY, requestNodeInstall(), "READY on disk: not installed again");
        assertEquals(1, fakeWorkspaceContainerRuntime.oneShotSpecs().size());
    }

    @Test
    void installerNeverMountsAWorkspaceOrRepository() throws Exception {
        requestNodeInstall();
        awaitFinishedNodeInstall();

        WorkspaceContainerSpec installerSpec = fakeWorkspaceContainerRuntime.oneShotSpecs().getFirst();
        assertEquals(List.of("mise", "install", "node@22.24.0"), installerSpec.command());
        assertEquals(1, installerSpec.mounts().size());
        assertEquals("/store", installerSpec.mounts().getFirst().containerPath());
        assertTrue(installerSpec.mounts().getFirst().hostPath().startsWith(storeRoot.resolve(".staging-linux-arm64")));
        assertFalse(installerSpec.mounts().getFirst().hostPath().startsWith(workspaceRoot));
        assertEquals("bridge", installerSpec.networkMode());
        assertEquals("securedev-installer:1", installerSpec.imageName(), "only the installer gets the curl image");
    }

    @Test
    void failedInstallIsNeverReadyAndLeavesNothingBehind() throws Exception {
        fakeWorkspaceContainerRuntime.setInstallExitCode(1);
        requestNodeInstall();
        ToolchainInstall nodeInstall = awaitFinishedNodeInstall();

        assertEquals(ToolchainInstallState.FAILED, nodeInstall.getState());
        assertEquals("mise install exited with code 1", nodeInstall.getFailureReason());
        assertFalse(Files.exists(storeRoot.resolve("linux-arm64/node/22.24.0")));
        assertStagingIsEmpty();
        verify(auditService).recordAuditEvent(AuditEventType.TOOLCHAIN_INSTALL_FAILED, OWNER_USER_ACCOUNT_ID,
                SHARED_PROJECT_ID, "node@22.24.0 linux-arm64: mise install exited with code 1");
        verify(auditService, never()).recordAuditEvent(eq(AuditEventType.TOOLCHAIN_INSTALLED), any(), any(), any());

        // A retry after the failure installs again and can succeed.
        fakeWorkspaceContainerRuntime.setInstallExitCode(0);
        assertEquals(ToolchainInstallState.QUEUED, requestNodeInstall());
        Thread.sleep(50);
        assertEquals(ToolchainInstallState.READY, awaitFinishedNodeInstall().getState());
    }

    @Test
    void installWithALinkOutsideItsFolderFails() throws Exception {
        fakeWorkspaceContainerRuntime.setInstallWithOutsideLink(true);
        requestNodeInstall();
        ToolchainInstall nodeInstall = awaitFinishedNodeInstall();

        assertEquals(ToolchainInstallState.FAILED, nodeInstall.getState());
        assertEquals("Install contains a link that points outside its folder", nodeInstall.getFailureReason());
        assertFalse(Files.exists(storeRoot.resolve("linux-arm64/node/22.24.0")));
    }

    @Test
    void readyVersionMissingOnDiskIsInstalledAgain() throws Exception {
        requestNodeInstall();
        awaitFinishedNodeInstall();
        org.springframework.util.FileSystemUtils.deleteRecursively(storeRoot.resolve("linux-arm64/node/22.24.0"));

        assertEquals(ToolchainInstallState.QUEUED, requestNodeInstall());
        Thread.sleep(50);
        assertEquals(ToolchainInstallState.READY, awaitFinishedNodeInstall().getState());
        assertEquals(2, fakeWorkspaceContainerRuntime.oneShotSpecs().size());
    }

    @Test
    void rustIsServedFromRustupsToolchainFolderWithoutTheOfflineDocs() throws Exception {
        toolchainInstallService.requestToolchainInstall("rust", "1.100.1", OWNER_USER_ACCOUNT_ID, SHARED_PROJECT_ID);
        ToolchainInstall rustInstall = null;
        for (int attempt = 0; attempt < 200 && (rustInstall == null
                || rustInstall.getState() == ToolchainInstallState.QUEUED
                || rustInstall.getState() == ToolchainInstallState.INSTALLING); attempt++) {
            Thread.sleep(25);
            rustInstall = toolchainInstallService.findToolchainInstall("rust", "1.100.1").orElse(null);
        }

        assertEquals(ToolchainInstallState.READY, rustInstall.getState());
        assertEquals("bin", rustInstall.getBinRelativePath());
        Path rustVersionDirectory = storeRoot.resolve("linux-arm64/rust/1.100.1");
        assertTrue(Files.isRegularFile(rustVersionDirectory.resolve("bin/cargo")));
        assertFalse(Files.isSymbolicLink(rustVersionDirectory), "the real folder, not mise's link to the proxies");
        assertFalse(Files.exists(rustVersionDirectory.resolve("share/doc")), "offline docs dropped");
        assertTrue(fakeWorkspaceContainerRuntime.oneShotSpecs().getFirst().environment().containsAll(List.of(
                "RUSTUP_HOME=/store/rustup", "CARGO_HOME=/store/cargo", "TMPDIR=/store/.tmp")));
        assertStagingIsEmpty();
    }

    @Test
    void startupDeletesOldStagingFolders() throws IOException {
        Path oldStaging = Files.createDirectories(storeRoot.resolve(".staging-linux-arm64/old-run/installs"));
        toolchainInstallService.failInterruptedToolchainInstalls();
        assertFalse(Files.exists(oldStaging));
        assertTrue(Files.isDirectory(storeRoot), "store root itself is kept");
    }

    private void assertStagingIsEmpty() throws IOException {
        Path stagingRoot = storeRoot.resolve(".staging-linux-arm64");
        if (Files.isDirectory(stagingRoot)) {
            try (Stream<Path> stagingEntries = Files.list(stagingRoot)) {
                assertEquals(0, stagingEntries.count(), "staging folders deleted");
            }
        }
    }
}
