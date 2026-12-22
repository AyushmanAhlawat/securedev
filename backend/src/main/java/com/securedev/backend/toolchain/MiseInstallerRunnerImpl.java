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

    private final WorkspaceContainerSpecFactory workspaceContainerSpecFactory;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final ToolchainProperties toolchainProperties;

    public MiseInstallerRunnerImpl(WorkspaceContainerSpecFactory workspaceContainerSpecFactory,
                                   WorkspaceContainerRuntime workspaceContainerRuntime,
                                   ToolchainProperties toolchainProperties) {
        this.workspaceContainerSpecFactory = workspaceContainerSpecFactory;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.toolchainProperties = toolchainProperties;
    }

    @Override
    public String resolveExactVersion(String toolName, String requestedVersion) {
        String toolArgument = ToolchainToolNames.STABLE_CHANNEL.equals(requestedVersion)
                ? toolName
                : toolName + "@" + requestedVersion;
        OneShotContainerResult latestResult = runMise(List.of("latest", toolArgument), null, RESOLVE_TIMEOUT);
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
        OneShotContainerResult installResult = runMise(List.of("install", toolName + "@" + exactVersion),
                stagingDirectory, toolchainProperties.installTimeout());
        if (!installResult.succeeded()) {
            throw new ToolchainInstallerException("mise install exited with code " + installResult.exitCode());
        }
    }

    @Override
    public Path finishInstalledVersionDirectory(String toolName, String exactVersion, Path stagingDirectory)
            throws IOException {
        if (!ToolchainToolNames.RUST.equals(toolName)) {
            return requireDirectory(stagingDirectory.resolve("installs").resolve(toolName).resolve(exactVersion));
        }
        Path rustToolchainDirectory = requireDirectory(findRustToolchainDirectory(stagingDirectory, exactVersion));
        FileSystemUtils.deleteRecursively(rustToolchainDirectory.resolve("share").resolve("doc"));
        return rustToolchainDirectory;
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

    private OneShotContainerResult runMise(List<String> miseArguments, Path stagingDirectory, Duration timeout) {
        try {
            return workspaceContainerRuntime.runOneShotContainer(
                    workspaceContainerSpecFactory.createInstallerContainerSpec(new InstallerContainerRequest(
                            toolchainProperties.installerImage(), miseArguments, stagingDirectory)),
                    timeout);
        } catch (WorkspaceContainerRuntimeException | WorkspaceContainerSpecRefusedException runtimeFailure) {
            throw new ToolchainInstallerException(runtimeFailure.getMessage()); // both are fixed, path-free texts
        }
    }

    private static String lastNonEmptyLine(String output) {
        String[] lines = (output == null ? "" : output).strip().split("\\R");
        return lines[lines.length - 1].strip();
    }
}
