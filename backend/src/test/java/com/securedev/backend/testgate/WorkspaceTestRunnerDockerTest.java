package com.securedev.backend.testgate;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.DockerWorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerImage;
import com.securedev.backend.runtime.WorkspaceContainerRequest;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import com.securedev.backend.terminal.PassThroughWorkTreeGuard;
import com.securedev.backend.toolchain.ProjectToolchainService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Feature T, real Docker: a tiny project's tests run in a real workspace container (from the image under test, this
 * run's own instance id) as "dev" — passing, failing, timing out, an output cap, a missing tool or folder, a live log.
 */
@EnabledIf("com.securedev.backend.runtime.DockerTestSupport#dockerWithBaseImageAvailable")
class WorkspaceTestRunnerDockerTest {

    private static final Long COMPANY_ID = 1L;
    private static final Long PROJECT_ID = 2L;
    private static final Long USER_ID = 7L;
    private static final Long RUN_ID = 41L;

    private Path testRoot;
    private String workspaceId;
    private WorkspaceContainerRuntime runtime;
    private String containerId;
    private final WorkspaceTestRunRepository repository = mock(WorkspaceTestRunRepository.class);
    private final ProjectToolchainService toolchainService = mock(ProjectToolchainService.class);
    private final AuditService auditService = mock(AuditService.class);

    @BeforeEach
    void containerWithATinyProject() throws IOException {
        testRoot = Files.createTempDirectory("securedev-test-runner").toRealPath();
        workspaceId = "ws-itest-t" + UUID.randomUUID().toString().substring(0, 8);
        Path workTree = Files.createDirectories(testRoot.resolve("workspaces").resolve(workspaceId));
        Files.writeString(workTree.resolve("README.md"), "tiny\n");
        Files.writeString(workTree.resolve("run-tests.sh"), "echo 'all good: 3 tests'\nexit 0\n");
        Files.writeString(workTree.resolve("failing-tests.sh"), "echo '1 of 3 tests failed'\nexit 3\n");
        Files.createDirectories(workTree.resolve("app")).resolve("app.test").toFile().createNewFile();
        Files.createDirectories(testRoot.resolve("toolchain-store/linux-test"));
        WorkspaceRuntimeProperties properties = new WorkspaceRuntimeProperties(DockerTestSupport.dockerHost(),
                DockerTestSupport.BASE_IMAGE, "securedev-base-tauri:1", 0.5, 512L * 1024 * 1024, 128,
                Duration.ofMinutes(30), 3, testRoot.resolve("workspaces").toString(), testRoot.resolve("caches").toString(),
                testRoot.resolve("toolchain-store").toString(), List.of());
        runtime = new DockerWorkspaceContainerRuntime(properties, DockerTestSupport.testRuntimeInstance());
        containerId = runtime.createContainer(new WorkspaceContainerSpecFactoryImpl(properties,
                TestCompanies.runtimeFolders(properties)).createWorkspaceContainerSpec(new WorkspaceContainerRequest(
                COMPANY_ID, workspaceId, workTree, WorkspaceContainerImage.BASE,
                testRoot.resolve("toolchain-store/linux-test"), List.of())));
        runtime.startContainer(containerId);
        when(toolchainService.proposeMissingToolchain(any(), anyString(), anyString())).thenReturn(true);
    }

    @AfterEach
    void removeContainer() throws IOException {
        runtime.removeContainer(containerId);
        FileSystemUtils.deleteRecursively(testRoot);
    }

    @Test
    void passingTestsRunAsDevInTheWorkspaceWithALiveLog() {
        WorkspaceTestRun run = run(new TestDefinition(List.of("test -f README.md", "test \"$(id -u)\" = 1000",
                "echo one; sleep 2; bash run-tests.sh"), null, 60), 262_144);
        assertEquals(TestRunState.PASSED, run.getRunState());
        assertTrue(run.getTestLog().contains("▶ test command 3 of 3\none\nall good: 3 tests"), run.getTestLog());
        assertFalse(run.isLogTruncated());
        verify(repository, atLeastOnce()).updateRunningLog(eq(COMPANY_ID), eq(RUN_ID),
                argThat(log -> log.contains("one") && !log.contains("all good")), anyBoolean());
        verify(auditService).recordAuditEvent(eq(AuditEventType.TEST_RUN_PASSED), eq(USER_ID), eq(PROJECT_ID),
                argThat(target -> target.startsWith(workspaceId + ": aaaaaaa, 3 commands, ")));
    }

    @Test
    void aFailingCommandStopsTheRunAndNamesItsNumberAndExitCode() {
        WorkspaceTestRun run = run(new TestDefinition(List.of("bash run-tests.sh", "bash failing-tests.sh",
                "echo never"), null, 60), 262_144);
        assertEquals(TestRunState.FAILED, run.getRunState());
        assertEquals(2, run.getFailedCommandNumber());
        assertEquals(3, run.getExitCode());
        assertNull(run.getFailureReason());
        assertFalse(run.getTestLog().contains("never"));
        verify(auditService).recordAuditEvent(eq(AuditEventType.TEST_RUN_FAILED), eq(USER_ID), eq(PROJECT_ID),
                argThat(target -> target.contains("command 2 of 3 failed (exit 3)")), eq(USER_ID));
    }

    @Test
    void theTimeLimitAndTheOutputCapHold() {
        Instant started = Instant.now();
        WorkspaceTestRun timedOut = run(new TestDefinition(List.of("sleep 60"), null, 2), 262_144);
        assertEquals(TestRunState.TIMED_OUT, timedOut.getRunState());
        assertTrue(Duration.between(started, Instant.now()).toSeconds() < 30, "ended by the limit");

        WorkspaceTestRun capped = run(new TestDefinition(List.of("head -c 100000 /dev/zero | tr '\\0' x"), null, 60), 2_000);
        assertEquals(TestRunState.PASSED, capped.getRunState());
        assertTrue(capped.isLogTruncated());
        assertTrue(capped.getTestLog().length() < 2_200, "capped: " + capped.getTestLog().length());
        assertTrue(capped.getTestLog().endsWith(WorkspaceTestRunnerImpl.TRUNCATION_NOTE));
    }

    @Test
    void aMissingToolOrFolderFailsWithAClearReasonAndAToolchainProposal() {
        WorkspaceTestRun cargo = run(new TestDefinition(List.of("CI=1 cargo test"), null, 60), 262_144);
        assertEquals(WorkspaceTestRun.FailureReason.MISSING_TOOL, cargo.getFailureReason());
        assertEquals("cargo", cargo.getMissingTool());
        assertTrue(cargo.getTestLog().contains("cargo is not available in this workspace. The rust toolchain was proposed"),
                cargo.getTestLog());
        verify(toolchainService).proposeMissingToolchain(PROJECT_ID, "rust", "stable");

        WorkspaceTestRun maven = run(new TestDefinition(List.of("mvn -q test"), null, 60), 262_144);
        assertEquals("mvn", maven.getMissingTool());
        assertTrue(maven.getTestLog().contains("mvn is not available in this workspace. The java and maven toolchains were "
                + "proposed under Project → Toolchains"), maven.getTestLog());
        verify(toolchainService).proposeMissingToolchain(PROJECT_ID, "java", "21");
        verify(toolchainService).proposeMissingToolchain(PROJECT_ID, "maven", "3.9");

        WorkspaceTestRun gradle = run(new TestDefinition(List.of("gradle test"), null, 60), 262_144);
        assertTrue(gradle.getTestLog().contains("SecureDev has no Gradle toolchain"), gradle.getTestLog());
        verify(toolchainService, never()).proposeMissingToolchain(any(), eq("gradle"), anyString());

        WorkspaceTestRun folder = run(new TestDefinition(List.of("ls"), "nope", 60), 262_144);
        assertEquals(WorkspaceTestRun.FailureReason.MISSING_FOLDER, folder.getFailureReason());
        assertEquals(TestRunState.PASSED, run(new TestDefinition(List.of("test -f app.test"), "app", 60), 262_144).getRunState());
    }

    private WorkspaceTestRun run(TestDefinition definition, int logMaxBytes) {
        WorkspaceTestRun testRun = new WorkspaceTestRun(COMPANY_ID, workspaceId, PROJECT_ID, USER_ID, "a".repeat(40), true,
                1, definition.commands().size(), Instant.now());
        ReflectionTestUtils.setField(testRun, "workspaceTestRunId", RUN_ID);
        when(repository.findByCompanyIdAndWorkspaceTestRunId(COMPANY_ID, RUN_ID)).thenReturn(Optional.of(testRun));
        WorkspaceTestRunnerImpl runner = new WorkspaceTestRunnerImpl(repository, runtime, new PassThroughWorkTreeGuard(),
                toolchainService, new TestGateProperties(10, Duration.ofMinutes(10), Duration.ofMinutes(60), logMaxBytes,
                Duration.ofSeconds(10), 60, 20), auditService, TestCompanies.fixedContext(COMPANY_ID), new SyncTaskExecutor());
        assertTrue(runner.startInBackground(RUN_ID, containerId, definition));
        return testRun;
    }
}
