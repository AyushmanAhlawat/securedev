package com.securedev.backend.testgate;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.config.TestRunAsyncConfig;
import com.securedev.backend.runtime.ContainerCommandResult;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.terminal.WorkspaceWorkTreeGuard;
import com.securedev.backend.toolchain.ProjectToolchainService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class WorkspaceTestRunnerImpl implements WorkspaceTestRunner {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceTestRunnerImpl.class);
    static final String TEST_USER = "1000:1000";
    static final String WORKSPACE_PATH = "/workspace";
    static final String TRUNCATION_NOTE = "\n[… output cut: a test log keeps at most the configured size]\n";
    private static final Duration CHECK_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration LIVE_LOG_INTERVAL = Duration.ofSeconds(1);
    private static final Pattern PROGRAM = Pattern.compile("^[A-Za-z0-9._+-]{1,40}$");
    private static final Pattern ENV_ASSIGNMENT = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*=.*$");
    /** A missing program → the SecureDev toolchains (Feature I; T-G1 for Java) that bring it, with the versions proposed. */
    private static final Map<String, Map<String, String>> TOOLCHAINS_OF_PROGRAM = Map.of(
            "node", Map.of("node", "22"), "npm", Map.of("node", "22"), "npx", Map.of("node", "22"),
            "pnpm", Map.of("pnpm", "9"), "yarn", Map.of("yarn", "1"),
            "cargo", Map.of("rust", "stable"), "rustc", Map.of("rust", "stable"),
            "java", Map.of("java", "21"), "javac", Map.of("java", "21"),
            "mvn", new java.util.TreeMap<>(Map.of("java", "21", "maven", "3.9")));
    /** No Gradle toolchain (its wrapper downloads Gradle from the internet, which a workspace cannot reach). */
    private static final Set<String> UNAVAILABLE_PROGRAMS = Set.of("gradle");

    private final WorkspaceTestRunRepository workspaceTestRunRepository;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final WorkspaceWorkTreeGuard workspaceWorkTreeGuard;
    private final ProjectToolchainService projectToolchainService;
    private final TestGateProperties testGateProperties;
    private final AuditService auditService;
    private final CompanyContext companyContext;
    private final TaskExecutor testRunExecutor;
    private final Clock clock = Clock.systemUTC();

    public WorkspaceTestRunnerImpl(WorkspaceTestRunRepository workspaceTestRunRepository,
                                   WorkspaceContainerRuntime workspaceContainerRuntime,
                                   WorkspaceWorkTreeGuard workspaceWorkTreeGuard,
                                   ProjectToolchainService projectToolchainService,
                                   TestGateProperties testGateProperties, AuditService auditService,
                                   CompanyContext companyContext,
                                   @Qualifier(TestRunAsyncConfig.TEST_RUN_EXECUTOR) TaskExecutor testRunExecutor) {
        this.workspaceTestRunRepository = workspaceTestRunRepository;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.workspaceWorkTreeGuard = workspaceWorkTreeGuard;
        this.projectToolchainService = projectToolchainService;
        this.testGateProperties = testGateProperties;
        this.auditService = auditService;
        this.companyContext = companyContext;
        this.testRunExecutor = testRunExecutor;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        int failedCount = failInterruptedRuns();
        if (failedCount > 0) {
            LOGGER.info("Marked {} interrupted test run(s) as FAILED", failedCount);
        }
    }

    @Override
    public boolean startInBackground(Long workspaceTestRunId, String workspaceContainerId, TestDefinition testDefinition) {
        try {
            testRunExecutor.execute(() -> run(workspaceTestRunId, workspaceContainerId, testDefinition));
            return true;
        } catch (TaskRejectedException poolFull) {
            WorkspaceTestRun testRun = load(workspaceTestRunId);
            finish(testRun, TestRunState.FAILED, null, null, WorkspaceTestRun.FailureReason.NOT_STARTED, null,
                    new LiveLog(testRun, 0).append("Tests were not started: too many test runs are going on.\n"));
            return false;
        }
    }

    @Override
    public int failInterruptedRuns() {
        List<WorkspaceTestRun> interruptedRuns = workspaceTestRunRepository.findAllByRunState(TestRunState.RUNNING);
        for (WorkspaceTestRun interruptedRun : interruptedRuns) {
            companyContext.runAs(interruptedRun.getCompanyId(), () -> {
                LiveLog log = new LiveLog(interruptedRun, Integer.MAX_VALUE);
                log.text.append(interruptedRun.getTestLog() == null ? "" : interruptedRun.getTestLog());
                finish(interruptedRun, TestRunState.FAILED, null, null, WorkspaceTestRun.FailureReason.RESTARTED, null,
                        log.append("\nTests stopped: SecureDev restarted.\n"));
            });
        }
        return interruptedRuns.size();
    }

    private void run(Long workspaceTestRunId, String workspaceContainerId, TestDefinition testDefinition) {
        WorkspaceTestRun testRun = load(workspaceTestRunId);
        LiveLog log = new LiveLog(testRun, testGateProperties.logMaxBytes());
        Instant deadline = clock.instant().plusSeconds(testDefinition.timeoutSeconds());
        String workingDirectory = testDefinition.workingFolder() == null ? WORKSPACE_PATH
                : WORKSPACE_PATH + "/" + testDefinition.workingFolder();
        List<String> commands = testDefinition.commands();
        try {
            if (testDefinition.workingFolder() != null && !check(testRun, workspaceContainerId, WORKSPACE_PATH,
                    "test -d \"$0\"", testDefinition.workingFolder())) {
                finish(testRun, TestRunState.FAILED, null, null, WorkspaceTestRun.FailureReason.MISSING_FOLDER, null,
                        log.append("The test folder " + testDefinition.workingFolder() + " is not in this workspace.\n"));
                return;
            }
            for (String command : commands) {
                String program = programOf(command);
                if (program != null && !check(testRun, workspaceContainerId, workingDirectory,
                        "command -v -- \"$0\" >/dev/null", program)) {
                    finish(testRun, TestRunState.FAILED, null, null, WorkspaceTestRun.FailureReason.MISSING_TOOL, program,
                            log.append(missingToolText(testRun.getSharedProjectId(), program)));
                    return;
                }
            }
            for (int index = 0; index < commands.size(); index++) {
                int commandNumber = index + 1;
                log.append("▶ test command " + commandNumber + " of " + commands.size() + "\n");
                Duration remaining = Duration.between(clock.instant(), deadline);
                if (remaining.isNegative() || remaining.isZero()) {
                    finish(testRun, TestRunState.TIMED_OUT, commandNumber, null, null, null, log);
                    return;
                }
                String command = commands.get(index);
                int room = log.room();
                Thread liveLogWriter = Thread.ofVirtual().name("test-run-live-log").start(log::writeWhileRunning);
                ContainerCommandResult result;
                try {
                    result = workspaceWorkTreeGuard.runWhenNotPaused(testRun.getWorkspaceId(), () ->
                            workspaceContainerRuntime.runCommandInContainer(workspaceContainerId, TEST_USER, workingDirectory,
                                    List.of("bash", "-lc", command), remaining, room, log::receive));
                } finally {
                    liveLogWriter.interrupt();
                }
                log.endCommand(result.outputTruncated());
                if (result.timedOut()) {
                    finish(testRun, TestRunState.TIMED_OUT, commandNumber, result.exitCode(), null, null, log);
                    return;
                }
                if (!result.succeeded()) {
                    finish(testRun, TestRunState.FAILED, commandNumber, result.exitCode(), null, null, log);
                    return;
                }
            }
            finish(testRun, TestRunState.PASSED, null, 0, null, null, log);
        } catch (WorkspaceContainerRuntimeException containerGone) {
            finish(testRun, TestRunState.FAILED, null, null, WorkspaceTestRun.FailureReason.CONTAINER_STOPPED, null,
                    log.append("\nTests stopped: the workspace container stopped or could not be reached.\n"));
        } catch (RuntimeException unexpected) {
            LOGGER.warn("Test run of {} failed ({})", testRun.getWorkspaceId(), unexpected.getClass().getSimpleName());
            finish(testRun, TestRunState.FAILED, null, null, WorkspaceTestRun.FailureReason.CONTAINER_STOPPED, null, log);
        }
    }

    /** A short check script ({@code $0} = the argument, never interpolated into the script). */
    private boolean check(WorkspaceTestRun testRun, String workspaceContainerId, String workingDirectory, String script,
                          String argument) {
        return workspaceWorkTreeGuard.runWhenNotPaused(testRun.getWorkspaceId(), () ->
                workspaceContainerRuntime.runCommandInContainer(workspaceContainerId, TEST_USER, workingDirectory,
                        List.of("bash", "-lc", script, argument), CHECK_TIMEOUT, 1024)).succeeded();
    }

    /** "CI=1 npm test" → "npm"; a path ("./mvnw") or anything unusual → null (not checked beforehand). */
    static String programOf(String command) {
        for (String word : command.strip().split("\\s+")) {
            if (ENV_ASSIGNMENT.matcher(word).matches()) {
                continue;
            }
            return PROGRAM.matcher(word).matches() ? word : null;
        }
        return null;
    }

    private String missingToolText(Long sharedProjectId, String program) {
        String missing = program + " is not available in this workspace.";
        if (UNAVAILABLE_PROGRAMS.contains(program)) {
            return missing + " SecureDev has no Gradle toolchain; use Maven or ask the project's owner.\n";
        }
        Map<String, String> toolchains = TOOLCHAINS_OF_PROGRAM.get(program);
        if (toolchains == null) {
            return missing + " Install it in the setup commands or ask the project's owner.\n";
        }
        boolean proposed = false;
        for (Map.Entry<String, String> toolchain : toolchains.entrySet()) {
            proposed |= projectToolchainService.proposeMissingToolchain(sharedProjectId, toolchain.getKey(), toolchain.getValue());
        }
        String names = String.join(" and ", toolchains.keySet());
        return missing + " The " + names + " toolchain" + (toolchains.size() > 1 ? "s " : " ")
                + (proposed ? (toolchains.size() > 1 ? "were proposed" : "was proposed") : (toolchains.size() > 1 ? "are listed" : "is listed"))
                + " under Project → Toolchains; once confirmed and ready, run the tests again.\n";
    }

    private void finish(WorkspaceTestRun testRun, TestRunState finalState, Integer failedCommandNumber, Integer exitCode,
                        WorkspaceTestRun.FailureReason failureReason, String missingTool, LiveLog log) {
        testRun.finish(finalState, failedCommandNumber, exitCode, failureReason, missingTool, log.finalText(),
                log.truncated, clock.instant());
        workspaceTestRunRepository.save(testRun);
        long seconds = testRun.duration().toSeconds();
        String target = testRun.getWorkspaceId() + ": " + TestGateImpl.shortSha(testRun.getCommitSha()) + ", ";
        if (finalState == TestRunState.PASSED) {
            auditService.recordAuditEvent(AuditEventType.TEST_RUN_PASSED, testRun.getUserAccountId(),
                    testRun.getSharedProjectId(), target + testRun.getCommandCount() + " commands, " + seconds + "s");
        } else {
            String failure = failureReason != null ? failureReason.name().toLowerCase().replace('_', ' ')
                    : finalState == TestRunState.TIMED_OUT ? "timed out at command " + failedCommandNumber + " of " + testRun.getCommandCount()
                    : "command " + failedCommandNumber + " of " + testRun.getCommandCount() + " failed (exit " + exitCode + ")";
            auditService.recordAuditEvent(AuditEventType.TEST_RUN_FAILED, testRun.getUserAccountId(),
                    testRun.getSharedProjectId(), target + failure + ", " + seconds + "s", testRun.getUserAccountId());
        }
        LOGGER.info("Test run {} of {} finished: {} in {}s", testRun.getWorkspaceTestRunId(), testRun.getWorkspaceId(),
                finalState, seconds);
    }

    private WorkspaceTestRun load(Long workspaceTestRunId) {
        return workspaceTestRunRepository.findByCompanyIdAndWorkspaceTestRunId(companyContext.requireCompanyId(),
                workspaceTestRunId).orElseThrow();
    }

    /**
     * The run's log: capped (whole characters), followed live — output arrives on Docker's thread; while a command
     * runs, new output is written to the row once a second.
     */
    private final class LiveLog {

        private final WorkspaceTestRun testRun;
        private final int maxBytes;
        private final StringBuilder text = new StringBuilder();
        private final ByteArrayOutputStream pendingBytes = new ByteArrayOutputStream();
        private int keptBytes;
        private boolean truncated;
        private boolean unwritten;

        LiveLog(WorkspaceTestRun testRun, int maxBytes) {
            this.testRun = testRun;
            this.maxBytes = maxBytes;
        }

        synchronized LiveLog append(String line) {
            byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
            int room = Math.max(0, maxBytes - keptBytes);
            if (bytes.length > room) {
                truncated = true;
                bytes = Arrays.copyOf(bytes, room);
            }
            keptBytes += bytes.length;
            text.append(wholeCharacters(bytes));
            writeLive();
            return this;
        }

        /** Output of the running command (already within {@link #room()}): may end mid-character. */
        synchronized void receive(byte[] chunk) {
            pendingBytes.writeBytes(chunk);
            keptBytes += chunk.length;
            String decoded = wholeCharacters(pendingBytes.toByteArray());
            byte[] used = decoded.getBytes(StandardCharsets.UTF_8);
            byte[] rest = Arrays.copyOfRange(pendingBytes.toByteArray(), used.length, pendingBytes.size());
            pendingBytes.reset();
            pendingBytes.writeBytes(rest);
            text.append(decoded);
            unwritten |= !decoded.isEmpty();
        }

        /** Until interrupted (the command ended): new output reaches the row once a second. */
        void writeWhileRunning() {
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    Thread.sleep(LIVE_LOG_INTERVAL);
                    synchronized (this) {
                        if (unwritten) {
                            writeLive();
                        }
                    }
                }
            } catch (InterruptedException commandEnded) {
                Thread.currentThread().interrupt();
            }
        }

        synchronized void endCommand(boolean outputTruncated) {
            truncated |= outputTruncated;
            pendingBytes.reset(); // a cut mid-character is dropped
            writeLive();
        }

        synchronized int room() {
            return Math.max(0, maxBytes - keptBytes);
        }

        synchronized String finalText() {
            return truncated ? text + TRUNCATION_NOTE : text.toString();
        }

        private void writeLive() {
            unwritten = false;
            if (testRun.getWorkspaceTestRunId() != null) {
                workspaceTestRunRepository.updateRunningLog(testRun.getCompanyId(), testRun.getWorkspaceTestRunId(),
                        text.toString(), truncated);
            }
        }

        /** The longest prefix of whole UTF-8 characters (an unfinished last character waits for its other bytes). */
        private static String wholeCharacters(byte[] bytes) {
            int end = bytes.length;
            for (int back = 1; back <= Math.min(3, bytes.length); back++) {
                int lead = bytes[bytes.length - back] & 0xFF;
                if ((lead & 0xC0) == 0x80) {
                    continue; // a continuation byte: look further back for its lead byte
                }
                int needed = lead >= 0xF0 ? 4 : lead >= 0xE0 ? 3 : lead >= 0xC0 ? 2 : 1;
                if (needed > back) {
                    end = bytes.length - back;
                }
                break;
            }
            return new String(bytes, 0, end, StandardCharsets.UTF_8);
        }
    }
}
