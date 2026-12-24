package com.securedev.backend.file;

import com.securedev.backend.runtime.ContainerFileHelperResult;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.terminal.RunningWorkspaceContainer;
import com.securedev.backend.terminal.TerminalSessionRegistry;
import com.securedev.backend.terminal.WorkspaceContainerService;
import com.securedev.backend.terminal.WorkspaceWorkTreeGuard;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs the image's file helper with docker exec as the workspace user. A stopped container is started first, like a
 * terminal open; one on an older image is recreated (terminals closed with a reason). A kernel without openat2 or an
 * image without the helper gives a fixed 503 (logged), never a silent 500 or recreate. The helper's output is NUL-separated fields; its exit code becomes an {@link
 * WorkspaceFileHelperException.Outcome} (container output never reaches a client).
 */
@Component
public class DockerWorkspaceFileHelper implements WorkspaceFileHelper {

    private static final Logger LOGGER = LoggerFactory.getLogger(DockerWorkspaceFileHelper.class);
    private static final Duration HELPER_TIMEOUT = Duration.ofSeconds(15);
    /** The 5 MB content plus its fields. */
    private static final int MAX_HELPER_OUTPUT_BYTES = FileContentRules.MAX_TEXT_BYTES + 64 * 1024;

    /** The command could not run / was not found: the container's image has no helper. */
    private static final Set<Integer> HELPER_MISSING_EXIT_CODES = Set.of(126, 127);
    private static final int UNSUPPORTED_KERNEL_EXIT_CODE = 22;
    static final String IMAGE_UPDATED_REASON = "SecureDev was updated \u2014 reopen the terminal";
    private static final Map<Integer, WorkspaceFileHelperException.Outcome> OUTCOMES_BY_EXIT_CODE = Map.ofEntries(
            Map.entry(10, WorkspaceFileHelperException.Outcome.NOT_FOUND),
            Map.entry(11, WorkspaceFileHelperException.Outcome.EXISTS),
            Map.entry(12, WorkspaceFileHelperException.Outcome.VERSION_MISMATCH),
            Map.entry(13, WorkspaceFileHelperException.Outcome.NOT_A_FILE),
            Map.entry(14, WorkspaceFileHelperException.Outcome.LINK_IN_PATH),
            Map.entry(15, WorkspaceFileHelperException.Outcome.TOO_LARGE),
            Map.entry(16, WorkspaceFileHelperException.Outcome.NOT_EMPTY),
            Map.entry(17, WorkspaceFileHelperException.Outcome.PARENT_NOT_FOLDER),
            Map.entry(18, WorkspaceFileHelperException.Outcome.NOT_A_FOLDER),
            Map.entry(19, WorkspaceFileHelperException.Outcome.OUTSIDE_WORKSPACE),
            Map.entry(20, WorkspaceFileHelperException.Outcome.REQUIRED_PARENT_MISSING),
            Map.entry(23, WorkspaceFileHelperException.Outcome.TOO_MANY_ENTRIES));
    /** File operations keep the workspace from being stopped as idle; recorded at most this often per workspace. */
    static final Duration ACTIVITY_RECORD_INTERVAL = Duration.ofSeconds(30);

    private final WorkspaceContainerService workspaceContainerService;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final WorkspaceWorkTreeGuard workspaceWorkTreeGuard;
    private final TerminalSessionRegistry terminalSessionRegistry;
    /** Checked once per server on the first run (self-test): null = not yet, false = every operation answers 503. */
    private volatile Boolean kernelSupported;
    private final AtomicBoolean unsupportedKernelLogged = new AtomicBoolean();
    private final Map<String, Instant> activityRecordedAt = new java.util.concurrent.ConcurrentHashMap<>();
    private final Clock clock;

    @Autowired
    public DockerWorkspaceFileHelper(WorkspaceContainerService workspaceContainerService,
                                     WorkspaceContainerRuntime workspaceContainerRuntime,
                                     WorkspaceWorkTreeGuard workspaceWorkTreeGuard,
                                     TerminalSessionRegistry terminalSessionRegistry) {
        this(workspaceContainerService, workspaceContainerRuntime, workspaceWorkTreeGuard, terminalSessionRegistry,
                Clock.systemUTC());
    }

    DockerWorkspaceFileHelper(WorkspaceContainerService workspaceContainerService,
                              WorkspaceContainerRuntime workspaceContainerRuntime,
                              WorkspaceWorkTreeGuard workspaceWorkTreeGuard,
                              TerminalSessionRegistry terminalSessionRegistry, Clock clock) {
        this.clock = clock;
        this.workspaceContainerService = workspaceContainerService;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.workspaceWorkTreeGuard = workspaceWorkTreeGuard;
        this.terminalSessionRegistry = terminalSessionRegistry;
    }

    @Override
    public FolderListing listFolder(WorkspaceAccessContext workspaceAccessContext, String relativePath) {
        List<byte[]> fields = fieldsOf(run(workspaceAccessContext,
                List.of("list", relativePath.isEmpty() ? "." : relativePath), null), Integer.MAX_VALUE);
        List<FolderEntry> entries = new ArrayList<>();
        for (int index = 1; index + 1 < fields.size(); index += 2) {
            entries.add(new FolderEntry(text(fields.get(index + 1)), text(fields.get(index)).equals("d")));
        }
        return new FolderListing(text(fields.getFirst()), List.copyOf(entries));
    }

    @Override
    public FileRead readFile(WorkspaceAccessContext workspaceAccessContext, String relativePath) {
        byte[] output = run(workspaceAccessContext, List.of("read", relativePath), null);
        List<byte[]> fields = fieldsOf(output, 2);
        int contentStart = fields.get(0).length + fields.get(1).length + 2;
        return new FileRead(text(fields.get(0)), Arrays.copyOfRange(output, contentStart, output.length),
                instantOf(fields.get(1)));
    }

    @Override
    public FileWritten saveFile(WorkspaceAccessContext workspaceAccessContext, String relativePath, byte[] content,
                                String expectedVersion) {
        List<byte[]> fields = fieldsOf(run(workspaceAccessContext, List.of("save", relativePath,
                expectedVersion == null ? "-" : expectedVersion, String.valueOf(content.length)), content), 2);
        return new FileWritten(text(fields.get(0)), instantOf(fields.get(1)), List.of());
    }

    @Override
    public FileWritten createFile(WorkspaceAccessContext workspaceAccessContext, String relativePath,
                                  int existingParents, byte[] content) {
        List<byte[]> fields = fieldsOf(run(workspaceAccessContext, List.of("create-file", relativePath,
                String.valueOf(existingParents), String.valueOf(content.length)), content), Integer.MAX_VALUE);
        return new FileWritten(FileContentVersions.versionOf(content), instantOf(fields.getFirst()),
                fields.subList(1, fields.size()).stream().map(DockerWorkspaceFileHelper::text).toList());
    }

    @Override
    public List<String> createFolder(WorkspaceAccessContext workspaceAccessContext, String relativePath,
                                     int existingParents) {
        return fieldsOf(run(workspaceAccessContext, List.of("create-folder", relativePath,
                String.valueOf(existingParents)), null), Integer.MAX_VALUE)
                .stream().map(DockerWorkspaceFileHelper::text).toList();
    }

    @Override
    public boolean renamePath(WorkspaceAccessContext workspaceAccessContext, String fromRelativePath,
                              String toRelativePath) {
        List<byte[]> fields = fieldsOf(run(workspaceAccessContext, List.of("rename", fromRelativePath, toRelativePath),
                null), 1);
        return text(fields.getFirst()).equals("d");
    }

    @Override
    public PathDeleted deletePath(WorkspaceAccessContext workspaceAccessContext, String relativePath, boolean recursive,
                                  int maxEntries) {
        List<byte[]> fields = fieldsOf(run(workspaceAccessContext, List.of("delete", relativePath, recursive ? "1" : "0",
                String.valueOf(maxEntries)), null), 2);
        try {
            return new PathDeleted(text(fields.get(0)).equals("d"), Integer.parseInt(text(fields.get(1))));
        } catch (NumberFormatException malformed) {
            throw new WorkspaceFileHelperException(WorkspaceFileHelperException.Outcome.FAILED);
        }
    }

    /**
     * The first run on this server checks the kernel (self-test); every run first makes sure the container runs the
     * current image. If the container stopped or went meanwhile, it is started (like a terminal open) once more.
     */
    private byte[] run(WorkspaceAccessContext workspaceAccessContext, List<String> helperArguments, byte[] content) {
        if (Boolean.FALSE.equals(kernelSupported)) {
            throw new WorkspaceFileHelperException(WorkspaceFileHelperException.Outcome.UNSUPPORTED_KERNEL);
        }
        String workspaceId = workspaceAccessContext.workspaceId();
        recordActivity(workspaceId);
        String containerId = currentContainer(workspaceAccessContext);
        try {
            return runChecked(workspaceId, containerId, helperArguments, content);
        } catch (WorkspaceContainerRuntimeException notRunning) {
            try {
                return runChecked(workspaceId, startContainer(workspaceAccessContext), helperArguments, content);
            } catch (WorkspaceContainerRuntimeException stillFailing) {
                LOGGER.warn("File helper did not run in workspace {}: {}", workspaceId, stillFailing.getMessage());
                throw new WorkspaceFileHelperException(WorkspaceFileHelperException.Outcome.FAILED);
            }
        }
    }

    /** C2 fix: a file operation is workspace activity (the idle reaper does not stop a container being edited). */
    private void recordActivity(String workspaceId) {
        Instant now = clock.instant();
        Instant previous = activityRecordedAt.get(workspaceId);
        if (previous != null && now.isBefore(previous.plus(ACTIVITY_RECORD_INTERVAL))) {
            return;
        }
        activityRecordedAt.put(workspaceId, now);
        workspaceContainerService.recordWorkspaceContainerActivity(workspaceId);
    }

    /**
     * C2-G5 (J1): production runs the helper's self-test once at start-up on this server's architecture; a failure
     * means every file operation answers the 503 at once (instead of finding out on the first one).
     */
    public void recordStartupSelfTest(boolean supported) {
        kernelSupported = supported;
        if (!supported && unsupportedKernelLogged.compareAndSet(false, true)) {
            LOGGER.error("File operations are unavailable: this server's kernel lacks openat2/renameat2 "
                    + "(Linux 5.6+ needed, not under emulation)");
        }
    }

    private byte[] runChecked(String workspaceId, String containerId, List<String> helperArguments, byte[] content) {
        if (kernelSupported == null) {
            outputOf(workspaceId, runLocked(workspaceId, containerId, List.of("self-test"), null));
            kernelSupported = true;
        }
        return outputOf(workspaceId, runLocked(workspaceId, containerId, helperArguments, content));
    }

    /**
     * The running container, recreated first when it runs an older image than the current one (SecureDev was
     * updated): open terminals are closed with a clear reason, never silently cut off.
     */
    private String currentContainer(WorkspaceAccessContext workspaceAccessContext) {
        String workspaceId = workspaceAccessContext.workspaceId();
        Optional<RunningWorkspaceContainer> runningContainer =
                workspaceContainerService.findRunningWorkspaceContainer(workspaceId);
        if (runningContainer.isEmpty()) {
            return startContainer(workspaceAccessContext);
        }
        try {
            if (workspaceContainerRuntime.runsCurrentImage(runningContainer.get().containerId())) {
                return runningContainer.get().containerId();
            }
        } catch (WorkspaceContainerRuntimeException goneMeanwhile) {
            return startContainer(workspaceAccessContext);
        }
        terminalSessionRegistry.closeWorkspaceTerminalSessions(workspaceId, CloseStatus.SERVICE_RESTARTED.getCode(),
                IMAGE_UPDATED_REASON);
        LOGGER.info("Workspace {} ran an older image; its container is recreated before a file operation", workspaceId);
        return startContainer(workspaceAccessContext);
    }

    private byte[] outputOf(String workspaceId, ContainerFileHelperResult result) {
        if (result.exitCode() == 0 && !result.outputTruncated() && !result.timedOut()) {
            return result.standardOutput();
        }
        if (result.exitCode() == UNSUPPORTED_KERNEL_EXIT_CODE) {
            kernelSupported = false;
            if (unsupportedKernelLogged.compareAndSet(false, true)) {
                LOGGER.error("File operations are unavailable: this server's kernel lacks openat2/renameat2 "
                        + "(Linux 5.6+ needed, not under emulation)");
            }
            throw new WorkspaceFileHelperException(WorkspaceFileHelperException.Outcome.UNSUPPORTED_KERNEL);
        }
        if (HELPER_MISSING_EXIT_CODES.contains(result.exitCode())) {
            LOGGER.error("Workspace {} container has no file helper (exit {})", workspaceId, result.exitCode());
            throw new WorkspaceFileHelperException(WorkspaceFileHelperException.Outcome.HELPER_MISSING);
        }
        WorkspaceFileHelperException.Outcome outcome = result.timedOut() || result.outputTruncated()
                ? WorkspaceFileHelperException.Outcome.FAILED
                : OUTCOMES_BY_EXIT_CODE.getOrDefault(result.exitCode(), WorkspaceFileHelperException.Outcome.FAILED);
        if (outcome == WorkspaceFileHelperException.Outcome.FAILED) {
            LOGGER.warn("File helper failed in workspace {} (exit {}, timed out {}, truncated {})", workspaceId,
                    result.exitCode(), result.timedOut(), result.outputTruncated());
        }
        throw new WorkspaceFileHelperException(outcome);
    }

    private ContainerFileHelperResult runLocked(String workspaceId, String containerId, List<String> helperArguments,
                                                byte[] content) {
        return workspaceWorkTreeGuard.withWorkTreeLock(workspaceId, () -> workspaceContainerRuntime.runFileHelper(
                containerId, helperArguments, content, HELPER_TIMEOUT, MAX_HELPER_OUTPUT_BYTES));
    }

    private String startContainer(WorkspaceAccessContext workspaceAccessContext) {
        return workspaceContainerService.ensureWorkspaceContainerRunning(
                workspaceAccessContext.projectAccessGrant().userAccountId(), workspaceAccessContext.workspaceId())
                .containerId();
    }

    /** Up to maxFields NUL-ended fields (whatever follows the last one is left out). */
    private static List<byte[]> fieldsOf(byte[] output, int maxFields) {
        List<byte[]> fields = new ArrayList<>();
        int start = 0;
        for (int index = 0; index < output.length && fields.size() < maxFields; index++) {
            if (output[index] == 0) {
                fields.add(Arrays.copyOfRange(output, start, index));
                start = index + 1;
            }
        }
        if (fields.isEmpty() || (maxFields != Integer.MAX_VALUE && fields.size() < maxFields)) {
            throw new WorkspaceFileHelperException(WorkspaceFileHelperException.Outcome.FAILED);
        }
        return fields;
    }

    private static String text(byte[] field) {
        return new String(field, StandardCharsets.UTF_8);
    }

    private static Instant instantOf(byte[] unixNanosField) {
        try {
            long unixNanos = Long.parseLong(text(unixNanosField));
            return Instant.ofEpochSecond(Math.floorDiv(unixNanos, 1_000_000_000L), Math.floorMod(unixNanos, 1_000_000_000L));
        } catch (NumberFormatException malformed) {
            throw new WorkspaceFileHelperException(WorkspaceFileHelperException.Outcome.FAILED);
        }
    }
}
