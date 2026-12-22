package com.securedev.backend.runtime;

import java.nio.file.Path;
import java.util.List;

/**
 * What the app asks for; {@link WorkspaceContainerSpecFactory} turns it into a checked, hardened spec.
 *
 * @param workspaceDirectoryPath      the workspace work tree (mounted rw at /workspace)
 * @param toolchainStoreDirectoryPath this CPU architecture's toolchain store (mounted ro)
 * @param toolchainBinDirectories     container paths under /opt/securedev/toolchains put first on PATH
 * @param networkName                 the workspace's own network ("securedev-&lt;workspaceId&gt;", shared only with the
 *                                    package gateway), or null for no network at all
 * @param projectEnvironment          the owner-confirmed dev env values (Feature I3); never logged; names SecureDev
 *                                    sets itself are ignored
 */
public record WorkspaceContainerRequest(
        Long companyId,
        String workspaceId,
        Path workspaceDirectoryPath,
        WorkspaceContainerImage workspaceContainerImage,
        Path toolchainStoreDirectoryPath,
        List<String> toolchainBinDirectories,
        String networkName,
        java.util.Map<String, String> projectEnvironment
) {

    public WorkspaceContainerRequest {
        toolchainBinDirectories = toolchainBinDirectories == null ? List.of() : List.copyOf(toolchainBinDirectories);
        projectEnvironment = projectEnvironment == null ? java.util.Map.of() : java.util.Map.copyOf(projectEnvironment);
    }

    /** No project env values. */
    public WorkspaceContainerRequest(Long companyId, String workspaceId, Path workspaceDirectoryPath,
                                     WorkspaceContainerImage workspaceContainerImage, Path toolchainStoreDirectoryPath,
                                     List<String> toolchainBinDirectories, String networkName) {
        this(companyId, workspaceId, workspaceDirectoryPath, workspaceContainerImage, toolchainStoreDirectoryPath,
                toolchainBinDirectories, networkName, java.util.Map.of());
    }

    /** No network (package installs impossible). */
    public WorkspaceContainerRequest(Long companyId, String workspaceId, Path workspaceDirectoryPath,
                                     WorkspaceContainerImage workspaceContainerImage, Path toolchainStoreDirectoryPath,
                                     List<String> toolchainBinDirectories) {
        this(companyId, workspaceId, workspaceDirectoryPath, workspaceContainerImage, toolchainStoreDirectoryPath,
                toolchainBinDirectories, null, java.util.Map.of());
    }

    @Override
    public String toString() {
        return "WorkspaceContainerRequest[" + workspaceId + ", " + workspaceContainerImage + "]";
    }
}
