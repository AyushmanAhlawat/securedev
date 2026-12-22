package com.securedev.backend.toolchain;

import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@Component
public class ToolchainStoreLocatorImpl implements ToolchainStoreLocator {

    static final String CONTAINER_STORE_PATH = "/opt/securedev/toolchains";

    private final Path storeRootDirectory;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    /** Docker's architecture does not change while the app runs: asked once. */
    private volatile String cachedArchitectureFolder;

    public ToolchainStoreLocatorImpl(ToolchainProperties toolchainProperties,
                                     WorkspaceContainerRuntime workspaceContainerRuntime) {
        this.storeRootDirectory = Paths.get(toolchainProperties.storeRootDirectory()).toAbsolutePath().normalize();
        this.workspaceContainerRuntime = workspaceContainerRuntime;
    }

    @Override
    public String architectureFolder() {
        String architectureFolder = cachedArchitectureFolder;
        if (architectureFolder == null) {
            architectureFolder = architectureFolderOf(workspaceContainerRuntime.dockerArchitecture());
            cachedArchitectureFolder = architectureFolder;
        }
        return architectureFolder;
    }

    static String architectureFolderOf(String dockerArchitecture) {
        return switch (dockerArchitecture == null ? "" : dockerArchitecture) {
            case "aarch64", "arm64" -> "linux-arm64";
            case "x86_64", "amd64" -> "linux-amd64";
            default -> throw new WorkspaceContainerRuntimeException("Unsupported Docker architecture");
        };
    }

    @Override
    public Path architectureStoreDirectory() {
        return storeRootDirectory.resolve(architectureFolder());
    }

    @Override
    public Path installDirectoryOf(String toolName, String exactVersion) {
        return architectureStoreDirectory().resolve(requireToolName(toolName)).resolve(requireExactVersion(exactVersion));
    }

    @Override
    public Path stagingRootDirectory() {
        return storeRootDirectory.resolve(".staging-" + architectureFolder());
    }

    @Override
    public String containerBinDirectoryOf(String toolName, String exactVersion, String binRelativePath) {
        String versionDirectory = CONTAINER_STORE_PATH + "/" + requireToolName(toolName) + "/" + requireExactVersion(exactVersion);
        return binRelativePath == null || binRelativePath.isEmpty() ? versionDirectory : versionDirectory + "/" + binRelativePath;
    }

    @Override
    public boolean isInsideArchitectureStore(Path path) {
        Path architectureStoreDirectory = architectureStoreDirectory();
        Path normalizedPath = path.toAbsolutePath().normalize();
        if (normalizedPath.equals(architectureStoreDirectory) || !normalizedPath.startsWith(architectureStoreDirectory)) {
            return false;
        }
        if (!Files.exists(normalizedPath)) {
            return true;
        }
        try {
            Path realStoreDirectory = architectureStoreDirectory.toRealPath();
            Path realPath = normalizedPath.toRealPath();
            return !realPath.equals(realStoreDirectory) && realPath.startsWith(realStoreDirectory);
        } catch (IOException ioException) {
            return false;
        }
    }

    private static String requireToolName(String toolName) {
        if (!ToolchainToolNames.isSupportedTool(toolName)) {
            throw new IllegalArgumentException("Unsupported tool");
        }
        return toolName;
    }

    private static String requireExactVersion(String exactVersion) {
        if (exactVersion == null || !ToolchainToolNames.EXACT_VERSION_PATTERN.matcher(exactVersion).matches()) {
            throw new IllegalArgumentException("Invalid exact version");
        }
        return exactVersion;
    }
}
