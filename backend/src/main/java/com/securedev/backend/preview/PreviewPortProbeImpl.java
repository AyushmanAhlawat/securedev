package com.securedev.backend.preview;

import com.securedev.backend.runtime.ContainerCommandResult;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.terminal.RunningWorkspaceContainer;
import com.securedev.backend.terminal.WorkspaceContainerService;
import com.securedev.backend.terminal.WorkspaceWorkTreeGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** {@code cat /proc/net/tcp /proc/net/tcp6} as dev: socket tables only, never command lines or env. */
@Component
public class PreviewPortProbeImpl implements PreviewPortProbe {

    private static final Logger LOGGER = LoggerFactory.getLogger(PreviewPortProbeImpl.class);
    private static final List<String> READ_SOCKET_TABLES = List.of("cat", "/proc/net/tcp", "/proc/net/tcp6");
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(5);
    private static final int MAX_OUTPUT_BYTES = 1_048_576;

    private final WorkspaceContainerService workspaceContainerService;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final WorkspaceWorkTreeGuard workspaceWorkTreeGuard;

    public PreviewPortProbeImpl(WorkspaceContainerService workspaceContainerService,
                                WorkspaceContainerRuntime workspaceContainerRuntime,
                                WorkspaceWorkTreeGuard workspaceWorkTreeGuard) {
        this.workspaceWorkTreeGuard = workspaceWorkTreeGuard;
        this.workspaceContainerService = workspaceContainerService;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
    }

    @Override
    public Optional<Map<Integer, Boolean>> listeningPorts(String workspaceId) {
        Optional<RunningWorkspaceContainer> runningWorkspaceContainer =
                workspaceContainerService.findRunningWorkspaceContainer(workspaceId);
        if (runningWorkspaceContainer.isEmpty()) {
            return Optional.empty();
        }
        try {
            // A missing tcp6 table (IPv6 off) only changes the exit code; the tcp table is still read.
            // C2 fix: never started during a git pause (it waits for the pause to end).
            ContainerCommandResult result = workspaceWorkTreeGuard.runWhenNotPaused(workspaceId, () ->
                    workspaceContainerRuntime.runCommandInContainer(runningWorkspaceContainer.get().containerId(),
                            "1000:1000", "/", READ_SOCKET_TABLES, PROBE_TIMEOUT, MAX_OUTPUT_BYTES));
            if (result.timedOut()) {
                return Optional.empty();
            }
            return Optional.of(ListeningSockets.parse(result.output()));
        } catch (WorkspaceContainerRuntimeException probeFailure) {
            LOGGER.debug("Listening ports of {} not read: {}", workspaceId, probeFailure.getMessage());
            return Optional.empty();
        }
    }
}
