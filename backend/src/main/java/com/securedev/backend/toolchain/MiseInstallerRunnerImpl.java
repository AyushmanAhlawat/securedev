package com.securedev.backend.toolchain;

import com.securedev.backend.runtime.InstallerContainerRequest;
import com.securedev.backend.runtime.OneShotContainerResult;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactory;
import com.securedev.backend.runtime.WorkspaceContainerSpecRefusedException;
import org.springframework.stereotype.Component;

import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

@Component
public class MiseInstallerRunnerImpl implements MiseInstallerRunner {

    private static final Duration RESOLVE_TIMEOUT = Duration.ofMinutes(2);
    /**
     * T-G1: Maven's own global settings in the store: every repository through the package gateway (the workspace
     * network reaches nothing else), the local repository in the workspace's private cache.
     */
    static final String MAVEN_GLOBAL_SETTINGS = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!-- Written by SecureDev: downloads go through the package gateway only. -->
            <settings xmlns="http://maven.apache.org/SETTINGS/1.2.0">
              <localRepository>/home/dev/.cache/m2/repository</localRepository>
              <interactiveMode>false</interactiveMode>
              <mirrors>
                <mirror>
                  <id>securedev-packages</id>
                  <name>SecureDev package gateway (Maven Central)</name>
                  <mirrorOf>*</mirrorOf>
                  <url>http://packages/maven2</url>
                </mirror>
              </mirrors>
            </settings>
            """;

    private final WorkspaceContainerSpecFactory workspaceContainerSpecFactory;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final ToolchainProperties toolchainProperties;
    private final PinnedToolchains pinnedToolchains;
    /** J1.8: restricted = only the allowed hosts, through the gateway (null = Docker's bridge, e.g. unit tests). */
    private final com.securedev.backend.packages.InstallerEgress installerEgress;

    public MiseInstallerRunnerImpl(WorkspaceContainerSpecFactory workspaceContainerSpecFactory,
                                   WorkspaceContainerRuntime workspaceContainerRuntime,
                                   ToolchainProperties toolchainProperties, PinnedToolchains pinnedToolchains) {
        this(workspaceContainerSpecFactory, workspaceContainerRuntime, toolchainProperties, pinnedToolchains, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public MiseInstallerRunnerImpl(WorkspaceContainerSpecFactory workspaceContainerSpecFactory,
                                   WorkspaceContainerRuntime workspaceContainerRuntime,
                                   ToolchainProperties toolchainProperties, PinnedToolchains pinnedToolchains,
                                   com.securedev.backend.packages.InstallerEgress installerEgress) {
        this.installerEgress = installerEgress;
        this.pinnedToolchains = pinnedToolchains;
        this.workspaceContainerSpecFactory = workspaceContainerSpecFactory;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.toolchainProperties = toolchainProperties;
    }

    @Override
    public String resolveExactVersion(String toolName, String requestedVersion) {
        if (pinnedToolchains.isPinned(toolName)) {
            return pinnedToolchains.findByRequestedVersion(toolName, requestedVersion)
                    .map(PinnedToolchains.PinnedToolchain::exactVersion)
                    .orElseThrow(() -> new ToolchainInstallerException(toolName + " " + requestedVersion + " is not pinned"));
        }
        String toolArgument = ToolchainToolNames.STABLE_CHANNEL.equals(requestedVersion)
                ? toolName
                : toolName + "@" + requestedVersion;
        OneShotContainerResult latestResult = runMise(List.of("latest", toolArgument), null, RESOLVE_TIMEOUT, false);
        if (!latestResult.succeeded()) {
            throw new ToolchainInstallerException("mise could not resolve " + toolName + " " + requestedVersion);
        }
        String exactVersion = lastNonEmptyLine(latestResult.standardOutput());
        if (!ToolchainToolNames.EXACT_VERSION_PATTERN.matcher(exactVersion).matches()) {
            throw new ToolchainInstallerException("mise did not return an exact version for " + toolName);
        }
        return exactVersion;
    }

    @Override
    public void installIntoStaging(String toolName, String exactVersion, Path stagingDirectory) {
        createInstallerTempDirectory(stagingDirectory);
        OneShotContainerResult installResult = pinnedToolchains.isPinned(toolName)
                ? runLockedInstall(toolName, exactVersion, stagingDirectory)
                : runMise(List.of("install", toolName + "@" + exactVersion), stagingDirectory,
                        toolchainProperties.installTimeout(), false);
        if (!installResult.succeeded()) {
            throw new ToolchainInstallerException("mise install exited with code " + installResult.exitCode());
        }
    }

    @Override
    public Path finishInstalledVersionDirectory(String toolName, String exactVersion, Path stagingDirectory)
            throws IOException {
        if (pinnedToolchains.isPinned(toolName)) {
            return finishPinnedVersionDirectory(toolName, exactVersion, stagingDirectory);
        }
        if (!ToolchainToolNames.RUST.equals(toolName)) {
            return requireDirectory(stagingDirectory.resolve("installs").resolve(toolName).resolve(exactVersion));
        }
        Path rustToolchainDirectory = requireDirectory(findRustToolchainDirectory(stagingDirectory, exactVersion));
        FileSystemUtils.deleteRecursively(rustToolchainDirectory.resolve("share").resolve("doc"));
        return rustToolchainDirectory;
    }

    /**
     * T-G1: only the pinned entry — a mise.toml naming its specifier and a mise.lock with its version and checksums, in the
     * staging folder's ".lock" — then `mise install <tool>` in locked mode (another version or archive is refused).
     */
    private OneShotContainerResult runLockedInstall(String toolName, String exactVersion, Path stagingDirectory) {
        PinnedToolchains.PinnedToolchain pinned = requirePinned(toolName, exactVersion);
        try {
            Path lockDirectory = Files.createDirectories(stagingDirectory.resolve(".lock"));
            // The lock answers a request by its specifier ("temurin-21") with its exact version and checksum.
            Files.writeString(lockDirectory.resolve("mise.toml"), "[tools]\n" + toolName + " = \"" + pinned.specifier() + "\"\n");
            Files.writeString(lockDirectory.resolve("mise.lock"), "lockfile_version = 3\n\n" + pinned.lockEntry());
        } catch (IOException ioException) {
            throw new ToolchainInstallerException("Staging folder could not be prepared");
        }
        return runMise(List.of("install", toolName), stagingDirectory, toolchainProperties.installTimeout(), true);
    }

    /** java: the JDK folder itself; maven: its apache-maven-x.y.z folder, with SecureDev's global settings. */
    private Path finishPinnedVersionDirectory(String toolName, String exactVersion, Path stagingDirectory) throws IOException {
        PinnedToolchains.PinnedToolchain pinned = requirePinned(toolName, exactVersion);
        Path installed = requireDirectory(stagingDirectory.resolve("installs").resolve(toolName).resolve(pinned.miseVersion()));
        if (!ToolchainToolNames.MAVEN.equals(toolName)) {
            return installed;
        }
        Path mavenHome = requireDirectory(installed.resolve("apache-maven-" + pinned.miseVersion()));
        Files.writeString(requireDirectory(mavenHome.resolve("conf")).resolve("settings.xml"), MAVEN_GLOBAL_SETTINGS);
        return mavenHome;
    }

    private PinnedToolchains.PinnedToolchain requirePinned(String toolName, String exactVersion) {
        return pinnedToolchains.findByExactVersion(toolName, exactVersion)
                .orElseThrow(() -> new ToolchainInstallerException(toolName + " " + exactVersion + " is not pinned"));
    }

    /** Exactly one "&lt;version&gt;-&lt;target triple&gt;" folder. */
    private static Path findRustToolchainDirectory(Path stagingDirectory, String exactVersion) throws IOException {
        Path toolchainsDirectory = stagingDirectory.resolve("rustup").resolve("toolchains");
        if (!Files.isDirectory(toolchainsDirectory, LinkOption.NOFOLLOW_LINKS)) {
            throw new ToolchainInstallerException("mise did not create the version folder");
        }
        try (Stream<Path> toolchainDirectories = Files.list(toolchainsDirectory)) {
            List<Path> matchingDirectories = toolchainDirectories
                    .filter(toolchainDirectory -> toolchainDirectory.getFileName().toString().startsWith(exactVersion + "-"))
                    .toList();
            if (matchingDirectories.size() != 1) {
                throw new ToolchainInstallerException("mise did not create exactly one rust toolchain folder");
            }
            return matchingDirectories.getFirst();
        }
    }

    private static Path requireDirectory(Path versionDirectory) {
        if (!Files.isDirectory(versionDirectory, LinkOption.NOFOLLOW_LINKS)) {
            throw new ToolchainInstallerException("mise did not create the version folder");
        }
        return versionDirectory;
    }

    /** rustup-init runs from TMPDIR, which points here (/store/.tmp): Docker's tmpfs /tmp is noexec. */
    private static void createInstallerTempDirectory(Path stagingDirectory) {
        try {
            Files.createDirectories(stagingDirectory.resolve(".tmp"));
        } catch (IOException ioException) {
            throw new ToolchainInstallerException("Staging folder could not be prepared");
        }
    }

    private OneShotContainerResult runMise(List<String> miseArguments, Path stagingDirectory, Duration timeout,
                                           boolean lockedInstall) {
        try {
            java.util.Optional<com.securedev.backend.packages.InstallerEgress.Route> route = installerEgress == null
                    ? java.util.Optional.empty() : installerEgress.route();
            return workspaceContainerRuntime.runOneShotContainer(
                    workspaceContainerSpecFactory.createInstallerContainerSpec(new InstallerContainerRequest(
                            toolchainProperties.installerImage(), miseArguments, stagingDirectory, lockedInstall,
                            route.map(com.securedev.backend.packages.InstallerEgress.Route::networkName).orElse(null),
                            route.map(com.securedev.backend.packages.InstallerEgress.Route::extraHosts).orElse(List.of()))),
                    timeout);
        } catch (WorkspaceContainerRuntimeException | WorkspaceContainerSpecRefusedException runtimeFailure) {
            throw new ToolchainInstallerException(runtimeFailure.getMessage()); // both are fixed, path-free texts
        } catch (IllegalStateException noRoute) {
            throw new ToolchainInstallerException("the installer's restricted route is not ready (package gateway)");
        }
    }

    private static String lastNonEmptyLine(String output) {
        String[] lines = (output == null ? "" : output).strip().split("\\R");
        return lines[lines.length - 1].strip();
    }
}
