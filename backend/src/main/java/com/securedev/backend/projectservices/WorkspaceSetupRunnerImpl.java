package com.securedev.backend.projectservices;

import com.securedev.backend.terminal.WorkspaceWorkTreeGuard;
import com.securedev.backend.workspace.WorkspaceService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.config.WorkspaceSetupAsyncConfig;
import com.securedev.backend.projectservices.dto.WorkspaceSetupLogResponse;
import com.securedev.backend.runtime.ContainerCommandResult;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class WorkspaceSetupRunnerImpl implements WorkspaceSetupRunner {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceSetupRunnerImpl.class);
    static final String SETUP_USER = "1000:1000";
    static final String SETUP_WORKING_DIRECTORY = "/workspace";
    static final String TRUNCATION_NOTE = "\n[… output cut: the setup log keeps at most the configured size]\n";

    private final ProjectServicesService projectServicesService;
    private final ProjectServicesProperties projectServicesProperties;
    private final WorkspaceSetupRunRepository workspaceSetupRunRepository;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final AuditService auditService;
    private final TaskExecutor workspaceSetupExecutor;
    private final CompanyContext companyContext;
    private final WorkspaceService workspaceService;
    private final WorkspaceWorkTreeGuard workspaceWorkTreeGuard;
    private final Clock clock = Clock.systemUTC();
    /** At most one run per workspace at a time (the row's RUNNING state is the durable part). */
    private final Set<String> runningWorkspaceIds = ConcurrentHashMap.newKeySet();

    public WorkspaceSetupRunnerImpl(ProjectServicesService projectServicesService,
                                    ProjectServicesProperties projectServicesProperties,
                                    WorkspaceSetupRunRepository workspaceSetupRunRepository,
                                    WorkspaceContainerRuntime workspaceContainerRuntime,
                                    AuditService auditService,
                                    @Qualifier(WorkspaceSetupAsyncConfig.WORKSPACE_SETUP_EXECUTOR)
                                    TaskExecutor workspaceSetupExecutor,
                                    CompanyContext companyContext,
                                    WorkspaceService workspaceService,
                                    WorkspaceWorkTreeGuard workspaceWorkTreeGuard) {
        this.workspaceService = workspaceService;
        this.workspaceWorkTreeGuard = workspaceWorkTreeGuard;
        this.companyContext = companyContext;
        this.projectServicesService = projectServicesService;
        this.projectServicesProperties = projectServicesProperties;
        this.workspaceSetupRunRepository = workspaceSetupRunRepository;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.auditService = auditService;
        this.workspaceSetupExecutor = workspaceSetupExecutor;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        int failedCount = failInterruptedSetupRuns();
        if (failedCount > 0) {
            LOGGER.info("Marked {} interrupted workspace setup run(s) as FAILED", failedCount);
        }
    }

    @Override
    public boolean startSetupIfNeeded(String workspaceId, Long sharedProjectId, String workspaceContainerId) {
        Optional<ConfirmedProjectServices> confirmed = projectServicesService.findConfirmedProjectServices(sharedProjectId);
        if (confirmed.isEmpty() || confirmed.get().definition().setup().isEmpty()) {
            return false;
        }
        int version = confirmed.get().version();
        Optional<WorkspaceSetupRun> latestRun = workspaceSetupRunRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId);
        // Once per confirmed version: a newer confirmation (re-approval) runs it again; nothing else does.
        if (latestRun.isPresent() && latestRun.get().getDefinitionVersion() >= version) {
            return false;
        }
        if (!runningWorkspaceIds.add(workspaceId)) {
            return false;
        }
        return startRun(workspaceId, sharedProjectId, workspaceContainerId, confirmed.get(), latestRun, 1,
                WorkspaceSetupRunReason.CONFIRMATION, null) == SetupRerunOutcome.STARTED;
    }

    @Override
    public SetupRerunOutcome checkRerun(String workspaceId, Long sharedProjectId) {
        Optional<ConfirmedProjectServices> confirmed = projectServicesService.findConfirmedProjectServices(sharedProjectId);
        if (confirmed.isEmpty() || confirmed.get().definition().setup().isEmpty()) {
            return SetupRerunOutcome.NO_SETUP;
        }
        boolean running = runningWorkspaceIds.contains(workspaceId) || workspaceSetupRunRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId)
                .filter(run -> run.getRunState() == WorkspaceSetupState.RUNNING).isPresent();
        return running ? SetupRerunOutcome.ALREADY_RUNNING : SetupRerunOutcome.STARTED;
    }

    @Override
    public SetupRerunOutcome rerunSetup(String workspaceId, Long sharedProjectId, String workspaceContainerId,
                                        Long requestedByUserAccountId) {
        SetupRerunOutcome check = checkRerun(workspaceId, sharedProjectId);
        if (check != SetupRerunOutcome.STARTED) {
            return check;
        }
        if (!runningWorkspaceIds.add(workspaceId)) {
            return SetupRerunOutcome.ALREADY_RUNNING;
        }
        ConfirmedProjectServices confirmed = projectServicesService.findConfirmedProjectServices(sharedProjectId).orElseThrow();
        Optional<WorkspaceSetupRun> latestRun = workspaceSetupRunRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId);
        // The next attempt of the same version; a newer version starts again at 1.
        int attemptNumber = latestRun.filter(run -> run.getDefinitionVersion() == confirmed.version())
                .map(run -> run.getAttemptNumber() + 1).orElse(1);
        return startRun(workspaceId, sharedProjectId, workspaceContainerId, confirmed, latestRun, attemptNumber,
                WorkspaceSetupRunReason.USER_REQUEST, requestedByUserAccountId);
    }

    /** The caller holds this workspace's place in {@link #runningWorkspaceIds}; it is released when the run ends. */
    private SetupRerunOutcome startRun(String workspaceId, Long sharedProjectId, String workspaceContainerId,
                                       ConfirmedProjectServices confirmed, Optional<WorkspaceSetupRun> latestRun,
                                       int attemptNumber, WorkspaceSetupRunReason runReason, Long requestedByUserAccountId) {
        List<String> setupCommands = confirmed.definition().setup();
        WorkspaceSetupRun setupRun = latestRun.orElseGet(() -> new WorkspaceSetupRun(companyContext.requireCompanyId(), workspaceId, sharedProjectId));
        setupRun.start(confirmed.version(), setupCommands.size(), clock.instant(), attemptNumber, runReason);
        WorkspaceSetupRun savedRun = workspaceSetupRunRepository.save(setupRun);
        if (runReason == WorkspaceSetupRunReason.USER_REQUEST) {
            // Before the run is handed over: always before its COMPLETED/FAILED entry.
            auditService.recordAuditEvent(AuditEventType.WORKSPACE_SETUP_RERUN_REQUESTED, requestedByUserAccountId,
                    sharedProjectId, workspaceId + ": v" + confirmed.version() + ", attempt " + attemptNumber);
        }
        try {
            workspaceSetupExecutor.execute(() -> runSetup(savedRun.getWorkspaceSetupRunId(), workspaceContainerId, setupCommands));
            return SetupRerunOutcome.STARTED;
        } catch (TaskRejectedException queueFull) {
            runningWorkspaceIds.remove(workspaceId);
            finish(savedRun, WorkspaceSetupState.FAILED, null, null, "Setup was not started: too many setups are running."
                    + " It starts again with the next terminal.\n", false);
            return SetupRerunOutcome.QUEUE_FULL;
        }
    }

    /** Commands one after another; stops at the first failure; one overall time limit. */
    private void runSetup(Long setupRunId, String workspaceContainerId, List<String> setupCommands) {
        WorkspaceSetupRun setupRun = workspaceSetupRunRepository.findByCompanyIdAndWorkspaceSetupRunId(companyContext.requireCompanyId(), setupRunId).orElseThrow();
        StringBuilder setupLog = new StringBuilder();
        int maxLogBytes = projectServicesProperties.setupLogMaxBytes();
        boolean logTruncated = false;
        Instant deadline = clock.instant().plus(projectServicesProperties.setupTimeout());
        logTruncated |= appendCapped(setupLog, attemptLine(setupRun), maxLogBytes);
        try {
            for (int index = 0; index < setupCommands.size(); index++) {
                int commandNumber = index + 1;
                logTruncated |= appendCapped(setupLog, "▶ setup command " + commandNumber + " of " + setupCommands.size() + "\n",
                        maxLogBytes);
                Duration remaining = Duration.between(clock.instant(), deadline);
                if (remaining.isNegative() || remaining.isZero()) {
                    finish(setupRun, WorkspaceSetupState.TIMED_OUT, commandNumber, null, setupLog.toString(), logTruncated);
                    return;
                }
                String command = setupCommands.get(index);
                int maxOutputBytes = Math.max(0, maxLogBytes - utf8Length(setupLog));
                // C2 fix: a command never starts while the container is paused for git (never FAILED because of it).
                ContainerCommandResult result = workspaceWorkTreeGuard.runWhenNotPaused(setupRun.getWorkspaceId(), () ->
                        workspaceContainerRuntime.runCommandInContainer(workspaceContainerId, SETUP_USER,
                                SETUP_WORKING_DIRECTORY, List.of("bash", "-lc", command), remaining, maxOutputBytes));
                logTruncated |= appendCapped(setupLog, result.output(), maxLogBytes) || result.outputTruncated();
                if (result.timedOut()) {
                    finish(setupRun, WorkspaceSetupState.TIMED_OUT, commandNumber, result.exitCode(), setupLog.toString(), logTruncated);
                    return;
                }
                if (!result.succeeded()) {
                    finish(setupRun, WorkspaceSetupState.FAILED, commandNumber, result.exitCode(), setupLog.toString(), logTruncated);
                    return;
                }
            }
            finish(setupRun, WorkspaceSetupState.SUCCEEDED, null, 0, setupLog.toString(), logTruncated);
        } catch (WorkspaceContainerRuntimeException containerGone) {
            appendCapped(setupLog, "\nSetup stopped: the workspace container stopped or could not be reached.\n", maxLogBytes);
            finish(setupRun, WorkspaceSetupState.FAILED, null, null, setupLog.toString(), logTruncated);
        } catch (RuntimeException unexpected) {
            LOGGER.warn("Setup of {} failed ({})", setupRun.getWorkspaceId(), unexpected.getClass().getSimpleName());
            finish(setupRun, WorkspaceSetupState.FAILED, null, null, setupLog.toString(), logTruncated);
        } finally {
            runningWorkspaceIds.remove(setupRun.getWorkspaceId());
        }
    }

    /** Which attempt this is and why it ran (never the command text). */
    static String attemptLine(WorkspaceSetupRun setupRun) {
        return "Attempt " + setupRun.getAttemptNumber() + ", " + (setupRun.getRunReason() == WorkspaceSetupRunReason.USER_REQUEST
                ? "requested by the user" : "after the owner confirmed v" + setupRun.getDefinitionVersion()) + "\n";
    }

    private void finish(WorkspaceSetupRun setupRun, WorkspaceSetupState finalState, Integer failedCommandNumber,
                        Integer exitCode, String setupLog, boolean logTruncated) {
        String keptLog = logTruncated ? setupLog + TRUNCATION_NOTE : setupLog;
        setupRun.finish(finalState, failedCommandNumber, exitCode, keptLog, logTruncated, clock.instant());
        workspaceSetupRunRepository.save(setupRun);
        long seconds = setupRun.duration().toSeconds();
        String target = setupRun.getWorkspaceId() + ": v" + setupRun.getDefinitionVersion() + ", ";
        if (finalState == WorkspaceSetupState.SUCCEEDED) {
            auditService.recordAuditEvent(AuditEventType.WORKSPACE_SETUP_COMPLETED, null, setupRun.getSharedProjectId(),
                    target + setupRun.getCommandCount() + " commands, " + seconds + "s");
        } else {
            String failure = finalState == WorkspaceSetupState.TIMED_OUT
                    ? "timed out at command " + failedCommandNumber + " of " + setupRun.getCommandCount()
                    : failedCommandNumber == null ? "stopped"
                    : "command " + failedCommandNumber + " of " + setupRun.getCommandCount() + " failed (exit " + exitCode + ")";
            auditService.recordAuditEvent(AuditEventType.WORKSPACE_SETUP_FAILED, null, setupRun.getSharedProjectId(),
                    target + failure + ", " + seconds + "s", workspaceService.findWorkspaceOwnership(setupRun.getWorkspaceId())
                            .map(ownership -> ownership.userAccountId()).orElse(null));
        }
        LOGGER.info("Setup of {} finished: {} in {}s", setupRun.getWorkspaceId(), finalState, seconds);
    }

    @Override
    public WorkspaceSetupLogResponse setupLog(String workspaceId) {
        return workspaceSetupRunRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId)
                .map(run -> new WorkspaceSetupLogResponse(workspaceId, run.getDefinitionVersion(), run.getRunState().name(),
                        run.getCommandCount(), run.getFailedCommandNumber(), run.getExitCode(), run.getStartedAt(),
                        run.getFinishedAt(), run.duration().toSeconds(), run.getSetupLog(), run.isLogTruncated(),
                        run.getAttemptNumber(), run.getRunReason().name()))
                .orElseGet(() -> new WorkspaceSetupLogResponse(workspaceId, null, "NONE", null, null, null, null, null,
                        null, null, null, null, null));
    }

    @Override
    public int failInterruptedSetupRuns() {
        List<WorkspaceSetupRun> interruptedRuns = workspaceSetupRunRepository.findAllByRunState(WorkspaceSetupState.RUNNING);
        for (WorkspaceSetupRun interruptedRun : interruptedRuns) {
            if (!runningWorkspaceIds.contains(interruptedRun.getWorkspaceId())) {
                companyContext.runAs(interruptedRun.getCompanyId(), () -> finish(interruptedRun,
                        WorkspaceSetupState.FAILED, null, null,
                        interruptedRun.getSetupLog() + "\nSetup stopped: SecureDev restarted.\n",
                        interruptedRun.isLogTruncated()));
            }
        }
        return interruptedRuns.size();
    }

    /** @return true if something had to be cut */
    private static boolean appendCapped(StringBuilder setupLog, String text, int maxLogBytes) {
        int room = maxLogBytes - utf8Length(setupLog);
        if (room <= 0) {
            return !text.isEmpty();
        }
        byte[] textBytes = text.getBytes(StandardCharsets.UTF_8);
        if (textBytes.length <= room) {
            setupLog.append(text);
            return false;
        }
        // Whole characters only.
        int keptCharacters = 0;
        int keptBytes = 0;
        while (keptCharacters < text.length()) {
            int codePoint = text.codePointAt(keptCharacters);
            int codePointBytes = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8).length;
            if (keptBytes + codePointBytes > room) {
                break;
            }
            keptBytes += codePointBytes;
            keptCharacters += Character.charCount(codePoint);
        }
        setupLog.append(text, 0, keptCharacters);
        return true;
    }

    private static int utf8Length(CharSequence text) {
        return text.toString().getBytes(StandardCharsets.UTF_8).length;
    }
}
