package com.securedev.backend.deploy;

import com.securedev.backend.runtime.OneShotContainerResult;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactory;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** J1: short-lived probe containers (the workspace lockdown, no network) for the production start-up checks. */
@Component
public class StartupProbes {

    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(60);
    static final String PROBE_FOLDER_PREFIX = ".securedev-probe-";

    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final WorkspaceContainerSpecFactory workspaceContainerSpecFactory;
    private final WorkspaceRuntimeProperties workspaceRuntimeProperties;

    public StartupProbes(WorkspaceContainerRuntime workspaceContainerRuntime,
                         WorkspaceContainerSpecFactory workspaceContainerSpecFactory,
                         WorkspaceRuntimeProperties workspaceRuntimeProperties) {
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.workspaceContainerSpecFactory = workspaceContainerSpecFactory;
        this.workspaceRuntimeProperties = workspaceRuntimeProperties;
    }

    /** Runs {@code command} as {@code containerUser} with a fresh folder inside {@code root} at /workspace. */
    public OneShotContainerResult run(Path root, String containerUser, List<String> command) {
        return withProbeFolder(root, probeFolder -> run(root, probeFolder, containerUser, command));
    }

    public OneShotContainerResult run(Path root, Path probeFolder, String containerUser, List<String> command) {
        return workspaceContainerRuntime.runOneShotContainer(workspaceContainerSpecFactory.createProbeContainerSpec(
                workspaceRuntimeProperties.baseImage(), containerUser, root, probeFolder, command), PROBE_TIMEOUT);
    }

    /** A fresh folder inside {@code root}, deleted afterwards. */
    public <T> T withProbeFolder(Path root, Function<Path, T> work) {
        Path probeFolder = root.resolve(PROBE_FOLDER_PREFIX + UUID.randomUUID().toString().substring(0, 8));
        try {
            Files.createDirectories(probeFolder);
            return work.apply(probeFolder);
        } catch (IOException ioException) {
            throw new IllegalStateException("The probe folder could not be created");
        } finally {
            try {
                FileSystemUtils.deleteRecursively(probeFolder);
            } catch (IOException ignored) {
                // A leftover probe folder is harmless; the next start creates a new one.
            }
        }
    }
}
