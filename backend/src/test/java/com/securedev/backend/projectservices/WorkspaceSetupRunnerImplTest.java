package com.securedev.backend.projectservices;

import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.runtime.ContainerCommandResult;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Feature I3 (S.11, S.13, S.14): setup runs once per confirmed version, again only after a new confirmation; stops
 * at the first failure; has an overall time limit; keeps a size-capped log; audits status and duration only; env
 * values and command text never reach the server log or the audit log.
 */
@ExtendWith(OutputCaptureExtension.class)
class WorkspaceSetupRunnerImplTest {

    private final Long companyId = 1L;

    private static final String WORKSPACE_ID = "ws-setup123";
    private static final Long PROJECT_ID = 9L;
    private static final String DEV_SECRET_LOOKING_VALUE = "mongodb://localhost:27017/app-dev-only";
    private static final String SETUP_COMMAND_TEXT = "cd frontend && npm install --no-audit";

    private final FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime = new FakeWorkspaceContainerRuntime();
    private final ProjectServicesService projectServicesService = mock(ProjectServicesService.class);
    private final AuditService auditService = mock(AuditService.class);
    private final AtomicReference<ConfirmedProjectServices> confirmed = new AtomicReference<>();
    private final Map<Long, WorkspaceSetupRun> storedRuns = new ConcurrentHashMap<>();
    private final AtomicLong nextRunId = new AtomicLong();
    private String workspaceContainerId;

    @BeforeEach
    void runningWorkspaceContainer() {
        workspaceContainerId = fakeWorkspaceContainerRuntime.createContainer(minimalWorkspaceSpec());
        fakeWorkspaceContainerRuntime.startContainer(workspaceContainerId);
        when(projectServicesService.findConfirmedProjectServices(PROJECT_ID))
                .thenAnswer(invocation -> Optional.ofNullable(confirmed.get()));
        confirm(1, List.of(SETUP_COMMAND_TEXT, "npm run build"));
    }

    /** The workspace belongs to member 42: a failed setup names them, so their Home alert reaches them. */
    private final com.securedev.backend.workspace.WorkspaceService workspaceService = workspaceOf42();

    private static com.securedev.backend.workspace.WorkspaceService workspaceOf42() {
        com.securedev.backend.workspace.WorkspaceService service =
                org.mockito.Mockito.mock(com.securedev.backend.workspace.WorkspaceService.class);
        when(service.findWorkspaceOwnership(WORKSPACE_ID)).thenReturn(Optional.of(
                new com.securedev.backend.workspace.WorkspaceOwnership(WORKSPACE_ID, PROJECT_ID, 42L, "dev42")));
        return service;
    }

    private WorkspaceSetupRunnerImpl runner(Duration setupTimeout, int logMaxBytes) {
        ProjectServicesProperties properties = new ProjectServicesProperties(Map.of(), 4, 50, 20, 10, setupTimeout,
                logMaxBytes, "service-data", 1.0, 1L, 1, false, false);
        return new WorkspaceSetupRunnerImpl(projectServicesService, properties, inMemoryRepository(),
                fakeWorkspaceContainerRuntime, auditService, Runnable::run, TestCompanies.fixedContext(companyId),
                workspaceService, gitPauses);
    }

    /** Like the real guard: one lock per workspace; a "git pause" pauses the container while holding it. */
    private final java.util.concurrent.locks.ReentrantLock workTreeLock = new java.util.concurrent.locks.ReentrantLock();
    private final com.securedev.backend.terminal.WorkspaceWorkTreeGuard gitPauses = new com.securedev.backend.terminal.WorkspaceWorkTreeGuard() {
        @Override
        public <T> T whileContainerPaused(String workspaceId, java.util.Collection<String> checkedRelativePaths,
                                          java.util.function.Supplier<T> hostWork) {
            return withWorkTreeLock(workspaceId, () -> {
                fakeWorkspaceContainerRuntime.pauseContainer(workspaceContainerId);
                try {
                    return hostWork.get();
                } finally {
                    fakeWorkspaceContainerRuntime.unpauseContainer(workspaceContainerId);
                }
            });
        }

        @Override
        public <T> T withWorkTreeLock(String workspaceId, java.util.function.Supplier<T> work) {
            workTreeLock.lock();
            try {
                return work.get();
            } finally {
                workTreeLock.unlock();
            }
        }
    };

    private void confirm(int version, List<String> setupCommands) {
        confirmed.set(new ConfirmedProjectServices(PROJECT_ID, version, new ProjectServicesDefinition(List.of(),
                Map.of("MONGO_URI", DEV_SECRET_LOOKING_VALUE), setupCommands, Map.of())));
    }

    @Test
    void setupRunsOnceAsDevWithEveryCommandInOrder() {
        WorkspaceSetupRunnerImpl runner = runner(Duration.ofMinutes(15), 262_144);

        assertTrue(runner.startSetupIfNeeded(WORKSPACE_ID, PROJECT_ID, workspaceContainerId));
        assertFalse(runner.startSetupIfNeeded(WORKSPACE_ID, PROJECT_ID, workspaceContainerId), "once per version");

        assertEquals(List.of(List.of("bash", "-lc", SETUP_COMMAND_TEXT), List.of("bash", "-lc", "npm run build")),
                fakeWorkspaceContainerRuntime.ranCommands());
        var setupLog = runner.setupLog(WORKSPACE_ID);
        assertEquals("SUCCEEDED", setupLog.state());
        assertEquals(1, setupLog.definitionVersion());
        assertEquals(2, setupLog.commandCount());
        assertEquals(0, setupLog.exitCode());
        // Feature C2: the log first says which attempt this is (never the command text).
        assertTrue(setupLog.log().startsWith("Attempt 1, after the owner confirmed v1\n▶ setup command 1 of 2\n"), setupLog.log());
        assertEquals(1, setupLog.attemptNumber());
        assertEquals("CONFIRMATION", setupLog.runReason());
        assertTrue(setupLog.log().contains("▶ setup command 2 of 2\n"));
        assertFalse(setupLog.logTruncated());
        verify(auditService).recordAuditEvent(AuditEventType.WORKSPACE_SETUP_COMPLETED, null, PROJECT_ID,
                WORKSPACE_ID + ": v1, 2 commands, 0s");
    }

    @Test
    void aSetupStartedDuringAGitPauseWaitsForItAndIsNeverFailedByIt() throws Exception {
        WorkspaceSetupRunnerImpl runner = runner(Duration.ofMinutes(15), 262_144);
        java.util.concurrent.CountDownLatch paused = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch gitDone = new java.util.concurrent.CountDownLatch(1);
        Thread git = new Thread(() -> gitPauses.whileContainerPaused(WORKSPACE_ID, List.of(), () -> {
            paused.countDown();
            try {
                gitDone.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        git.start();
        assertTrue(paused.await(5, java.util.concurrent.TimeUnit.SECONDS));
        assertTrue(fakeWorkspaceContainerRuntime.isPaused(workspaceContainerId));

        Thread setup = new Thread(() -> runner.startSetupIfNeeded(WORKSPACE_ID, PROJECT_ID, workspaceContainerId));
        setup.start();
        setup.join(300);
        assertTrue(setup.isAlive(), "the first command waits for the pause to end");
        assertTrue(fakeWorkspaceContainerRuntime.ranCommands().isEmpty(), "nothing started while paused");

        gitDone.countDown();
        git.join(5_000);
        setup.join(5_000);
        assertEquals("SUCCEEDED", runner.setupLog(WORKSPACE_ID).state());
        assertEquals(2, fakeWorkspaceContainerRuntime.ranCommands().size());
    }

    @Test
    void aPauseThatSlipsInBeforeTheStartIsTriedAgainAndTheRetriesAreBounded() {
        java.util.concurrent.atomic.AtomicInteger starts = new java.util.concurrent.atomic.AtomicInteger();
        String answer = gitPauses.runWhenNotPaused(WORKSPACE_ID, () -> {
            if (starts.incrementAndGet() < 3) {
                throw new com.securedev.backend.runtime.WorkspaceContainerPausedException();
            }
            return "ran";
        });
        assertEquals("ran", answer);
        assertEquals(3, starts.get());

        starts.set(0);
        org.junit.jupiter.api.Assertions.assertThrows(com.securedev.backend.runtime.WorkspaceContainerPausedException.class,
                () -> gitPauses.runWhenNotPaused(WORKSPACE_ID, () -> {
                    starts.incrementAndGet();
                    throw new com.securedev.backend.runtime.WorkspaceContainerPausedException();
                }));
        assertEquals(com.securedev.backend.terminal.WorkspaceWorkTreeGuard.MAX_PAUSED_STARTS, starts.get());
        // Any other failure is not retried.
        starts.set(0);
        org.junit.jupiter.api.Assertions.assertThrows(com.securedev.backend.runtime.WorkspaceContainerRuntimeException.class,
                () -> gitPauses.runWhenNotPaused(WORKSPACE_ID, () -> {
                    starts.incrementAndGet();
                    throw new com.securedev.backend.runtime.WorkspaceContainerRuntimeException("gone");
                }));
        assertEquals(1, starts.get());
    }

    @Test
    void itRunsAgainOnlyAfterTheOwnerConfirmsANewVersion() {
        WorkspaceSetupRunnerImpl runner = runner(Duration.ofMinutes(15), 262_144);
        runner.startSetupIfNeeded(WORKSPACE_ID, PROJECT_ID, workspaceContainerId);
        int commandsAfterFirstRun = fakeWorkspaceContainerRuntime.ranCommands().size();

        assertFalse(runner.startSetupIfNeeded(WORKSPACE_ID, PROJECT_ID, workspaceContainerId), "same version: no");
        confirm(2, List.of("npm ci"));
        assertTrue(runner.startSetupIfNeeded(WORKSPACE_ID, PROJECT_ID, workspaceContainerId), "re-approved: yes");

        assertEquals(commandsAfterFirstRun + 1, fakeWorkspaceContainerRuntime.ranCommands().size());
        assertEquals(2, runner.setupLog(WORKSPACE_ID).definitionVersion());
        confirm(3, List.of());
        assertFalse(runner.startSetupIfNeeded(WORKSPACE_ID, PROJECT_ID, workspaceContainerId), "nothing to run");
    }

    @Test
    void theFirstFailingCommandStopsTheSetup() {
        fakeWorkspaceContainerRuntime.respondToCommandsWith((command, timeout, maxBytes) ->
                new ContainerCommandResult(3, "npm ERR! missing script\n", false, false));
        WorkspaceSetupRunnerImpl runner = runner(Duration.ofMinutes(15), 262_144);

        runner.startSetupIfNeeded(WORKSPACE_ID, PROJECT_ID, workspaceContainerId);

        assertEquals(1, fakeWorkspaceContainerRuntime.ranCommands().size(), "the second one never ran");
        var setupLog = runner.setupLog(WORKSPACE_ID);
        assertEquals("FAILED", setupLog.state());
        assertEquals(1, setupLog.failedCommandNumber());
        assertEquals(3, setupLog.exitCode());
        assertTrue(setupLog.log().contains("npm ERR! missing script"));
        verify(auditService).recordAuditEvent(AuditEventType.WORKSPACE_SETUP_FAILED, null, PROJECT_ID,
                WORKSPACE_ID + ": v1, command 1 of 2 failed (exit 3), 0s", 42L);
    }

    @Test
    void theTimeLimitCoversTheWholeSetupAndATimeoutIsReported() {
        AtomicReference<Duration> givenTimeout = new AtomicReference<>();
        fakeWorkspaceContainerRuntime.respondToCommandsWith((command, timeout, maxBytes) -> {
            givenTimeout.set(timeout);
            return new ContainerCommandResult(124, "still installing…\n", false, true);
        });
        WorkspaceSetupRunnerImpl runner = runner(Duration.ofSeconds(90), 262_144);

        runner.startSetupIfNeeded(WORKSPACE_ID, PROJECT_ID, workspaceContainerId);

        assertTrue(givenTimeout.get().compareTo(Duration.ofSeconds(90)) <= 0, "never more than the limit");
        assertTrue(givenTimeout.get().compareTo(Duration.ofSeconds(80)) > 0, "the remaining time");
        var setupLog = runner.setupLog(WORKSPACE_ID);
        assertEquals("TIMED_OUT", setupLog.state());
        assertEquals(1, setupLog.failedCommandNumber());
        verify(auditService).recordAuditEvent(AuditEventType.WORKSPACE_SETUP_FAILED, null, PROJECT_ID,
                WORKSPACE_ID + ": v1, timed out at command 1 of 2, 0s", 42L);
    }

    @Test
    void theLogIsCappedOnWholeCharacters() {
        fakeWorkspaceContainerRuntime.respondToCommandsWith((command, timeout, maxBytes) ->
                new ContainerCommandResult(0, "é".repeat(Math.max(0, maxBytes)), maxBytes < 5000, false));
        WorkspaceSetupRunnerImpl runner = runner(Duration.ofMinutes(15), 1_000);

        runner.startSetupIfNeeded(WORKSPACE_ID, PROJECT_ID, workspaceContainerId);

        var setupLog = runner.setupLog(WORKSPACE_ID);
        assertTrue(setupLog.logTruncated());
        String logWithoutNote = setupLog.log().replace(WorkspaceSetupRunnerImpl.TRUNCATION_NOTE, "");
        assertTrue(logWithoutNote.getBytes(StandardCharsets.UTF_8).length <= 1_000, "within the cap");
        assertFalse(logWithoutNote.contains("�"), "no broken characters");
        assertTrue(setupLog.log().endsWith(WorkspaceSetupRunnerImpl.TRUNCATION_NOTE));
    }

    @Test
    void envValuesAndCommandTextNeverReachTheServerLogOrTheAudit(CapturedOutput capturedOutput) {
        fakeWorkspaceContainerRuntime.respondToCommandsWith((command, timeout, maxBytes) ->
                new ContainerCommandResult(0, "connecting to " + DEV_SECRET_LOOKING_VALUE + "\n", false, false));
        WorkspaceSetupRunnerImpl runner = runner(Duration.ofMinutes(15), 262_144);

        runner.startSetupIfNeeded(WORKSPACE_ID, PROJECT_ID, workspaceContainerId);

        assertTrue(runner.setupLog(WORKSPACE_ID).log().contains(DEV_SECRET_LOOKING_VALUE),
                "the member's own log keeps their output");
        assertFalse(capturedOutput.getAll().contains(DEV_SECRET_LOOKING_VALUE), "never in the server log");
        assertFalse(capturedOutput.getAll().contains(SETUP_COMMAND_TEXT));
        ArgumentCaptor<String> auditTargets = ArgumentCaptor.forClass(String.class);
        verify(auditService, atLeastOnce()).recordAuditEvent(any(), any(), any(), auditTargets.capture());
        auditTargets.getAllValues().forEach(auditTarget -> {
            assertFalse(auditTarget.contains(DEV_SECRET_LOOKING_VALUE), auditTarget);
            assertFalse(auditTarget.contains("npm"), auditTarget);
        });
    }

    @Test
    void aStoppedContainerFailsTheSetupAndARestartMarksInterruptedRuns() throws Exception {
        WorkspaceSetupRunnerImpl runner = runner(Duration.ofMinutes(15), 262_144);
        fakeWorkspaceContainerRuntime.stopContainer(workspaceContainerId);

        runner.startSetupIfNeeded(WORKSPACE_ID, PROJECT_ID, workspaceContainerId);
        var setupLog = runner.setupLog(WORKSPACE_ID);
        assertEquals("FAILED", setupLog.state());
        assertNull(setupLog.failedCommandNumber());
        assertTrue(setupLog.log().contains("the workspace container stopped"));

        WorkspaceSetupRun interrupted = new WorkspaceSetupRun(companyId, "ws-other123", PROJECT_ID);
        interrupted.start(1, 2, java.time.Instant.now());
        storeWithId(interrupted);
        assertEquals(1, runner.failInterruptedSetupRuns());
        assertEquals("FAILED", runner.setupLog("ws-other123").state());
        assertTrue(runner.setupLog("ws-other123").log().contains("SecureDev restarted"));
    }

    // ---------- Feature C2: run setup again ----------

    @Test
    void aRerunAfterAFailureRunsTheNextAttemptAndIsAuditedFirst(CapturedOutput capturedOutput) {
        fakeWorkspaceContainerRuntime.respondToCommandsWith((command, timeout, maxBytes) ->
                new ContainerCommandResult(1, "npm ERR! " + DEV_SECRET_LOOKING_VALUE + "\n", false, false));
        WorkspaceSetupRunnerImpl runner = runner(Duration.ofMinutes(15), 262_144);
        runner.startSetupIfNeeded(WORKSPACE_ID, PROJECT_ID, workspaceContainerId);
        assertEquals("FAILED", runner.setupLog(WORKSPACE_ID).state());
        assertFalse(runner.startSetupIfNeeded(WORKSPACE_ID, PROJECT_ID, workspaceContainerId), "no automatic retry");

        fakeWorkspaceContainerRuntime.respondToCommandsWith((command, timeout, maxBytes) ->
                new ContainerCommandResult(0, "added 1 package\n", false, false));
        assertEquals(SetupRerunOutcome.STARTED, runner.rerunSetup(WORKSPACE_ID, PROJECT_ID, workspaceContainerId, 77L));

        var setupLog = runner.setupLog(WORKSPACE_ID);
        assertEquals("SUCCEEDED", setupLog.state());
        assertEquals(2, setupLog.attemptNumber());
        assertEquals("USER_REQUEST", setupLog.runReason());
        assertTrue(setupLog.log().startsWith("Attempt 2, requested by the user\n"), setupLog.log());
        assertEquals(SetupRerunOutcome.STARTED, runner.rerunSetup(WORKSPACE_ID, PROJECT_ID, workspaceContainerId, 77L));
        assertEquals(3, runner.setupLog(WORKSPACE_ID).attemptNumber());

        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(auditService);
        inOrder.verify(auditService).recordAuditEvent(AuditEventType.WORKSPACE_SETUP_FAILED, null, PROJECT_ID,
                WORKSPACE_ID + ": v1, command 1 of 2 failed (exit 1), 0s", 42L);
        inOrder.verify(auditService).recordAuditEvent(AuditEventType.WORKSPACE_SETUP_RERUN_REQUESTED, 77L, PROJECT_ID,
                WORKSPACE_ID + ": v1, attempt 2");
        inOrder.verify(auditService).recordAuditEvent(AuditEventType.WORKSPACE_SETUP_COMPLETED, null, PROJECT_ID,
                WORKSPACE_ID + ": v1, 2 commands, 0s");
        ArgumentCaptor<String> auditTargets = ArgumentCaptor.forClass(String.class);
        verify(auditService, atLeastOnce()).recordAuditEvent(any(), any(), any(), auditTargets.capture());
        auditTargets.getAllValues().forEach(auditTarget -> {
            assertFalse(auditTarget.contains("npm"), auditTarget);
            assertFalse(auditTarget.contains(DEV_SECRET_LOOKING_VALUE), auditTarget);
        });
        assertFalse(capturedOutput.getAll().contains(DEV_SECRET_LOOKING_VALUE), "output never in the server log");
        assertFalse(capturedOutput.getAll().contains(SETUP_COMMAND_TEXT), "commands never in the server log");
    }

    @Test
    void aRerunIsRefusedWhileRunningAndWithoutSetupAndANewVersionStartsAtAttemptOne() throws Exception {
        WorkspaceSetupRunnerImpl runner = runner(Duration.ofMinutes(15), 262_144);
        WorkspaceSetupRun running = new WorkspaceSetupRun(companyId, WORKSPACE_ID, PROJECT_ID);
        running.start(1, 2, java.time.Instant.now());
        storeWithId(running);
        assertEquals(SetupRerunOutcome.ALREADY_RUNNING, runner.checkRerun(WORKSPACE_ID, PROJECT_ID));
        assertEquals(SetupRerunOutcome.ALREADY_RUNNING, runner.rerunSetup(WORKSPACE_ID, PROJECT_ID, workspaceContainerId, 77L));
        assertTrue(fakeWorkspaceContainerRuntime.ranCommands().isEmpty());

        running.finish(WorkspaceSetupState.FAILED, 1, 1, "", false, java.time.Instant.now());
        confirm(2, List.of("npm ci"));
        assertEquals(SetupRerunOutcome.STARTED, runner.rerunSetup(WORKSPACE_ID, PROJECT_ID, workspaceContainerId, 77L));
        assertEquals(1, runner.setupLog(WORKSPACE_ID).attemptNumber(), "a newer version starts again at 1");
        assertEquals(2, runner.setupLog(WORKSPACE_ID).definitionVersion());

        confirm(3, List.of());
        assertEquals(SetupRerunOutcome.NO_SETUP, runner.rerunSetup(WORKSPACE_ID, PROJECT_ID, workspaceContainerId, 77L));
        confirmed.set(null);
        assertEquals(SetupRerunOutcome.NO_SETUP, runner.checkRerun(WORKSPACE_ID, PROJECT_ID));
    }

    @Test
    void noSetupLogYetIsNone() {
        assertEquals("NONE", runner(Duration.ofMinutes(1), 1_000).setupLog("ws-never000").state());
    }

    // ---------- helpers ----------

    private WorkspaceSetupRunRepository inMemoryRepository() {
        WorkspaceSetupRunRepository repository = mock(WorkspaceSetupRunRepository.class);
        when(repository.save(any(WorkspaceSetupRun.class))).thenAnswer(invocation -> storeWithId(invocation.getArgument(0)));
        when(repository.findByCompanyIdAndWorkspaceSetupRunId(any(), any()))
                .thenAnswer(invocation -> Optional.ofNullable(storedRuns.get(invocation.<Long>getArgument(1))));
        when(repository.findByCompanyIdAndWorkspaceId(any(), anyString())).thenAnswer(invocation -> storedRuns.values()
                .stream().filter(run -> run.getWorkspaceId().equals(invocation.getArgument(1))).findFirst());
        when(repository.findAllByRunState(any())).thenAnswer(invocation -> storedRuns.values().stream()
                .filter(run -> run.getRunState() == invocation.getArgument(0)).toList());
        return repository;
    }

    private WorkspaceSetupRun storeWithId(WorkspaceSetupRun run) throws Exception {
        if (run.getWorkspaceSetupRunId() == null) {
            Field idField = WorkspaceSetupRun.class.getDeclaredField("workspaceSetupRunId");
            idField.setAccessible(true);
            idField.set(run, nextRunId.incrementAndGet());
        }
        storedRuns.put(run.getWorkspaceSetupRunId(), run);
        return run;
    }

    private static com.securedev.backend.runtime.WorkspaceContainerSpec minimalWorkspaceSpec() {
        return new com.securedev.backend.runtime.WorkspaceContainerSpec("securedev-" + WORKSPACE_ID, "securedev-base:1",
                WORKSPACE_ID, "1000:1000", "/workspace", List.of("sleep", "infinity"), List.of(),
                Map.of("managed-by", "securedev", "securedev.workspace-id", WORKSPACE_ID), List.of(), Map.of(), "none",
                true, List.of("ALL"), List.of(), 1, 1, 1, 1);
    }
}
