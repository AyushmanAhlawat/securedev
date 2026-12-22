package com.securedev.backend.runtime;

import com.securedev.backend.company.TestCompanies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Paths;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checkpoint helper, NOT part of the normal run: starts the container of one real workspace (from the
 * backend folder's workspaces/) and leaves it running so it can be inspected with "docker inspect".
 * It never writes into the workspace. Run only on request:
 * <pre>mvn test -Dtest=LiveWorkspaceContainerCheckTest -Dsecuredev.live-workspace-id=ws-xxxxxxxx</pre>
 * Optional: -Dsecuredev.live-toolchain-bins=/opt/securedev/toolchains/node/22.24.0/bin,... (the confirmed
 * versions' bin folders, as GET /toolchains reports them) to get the same PATH the container service builds.
 */
@EnabledIfSystemProperty(named = "securedev.live-workspace-id", matches = "ws-[A-Za-z0-9-]{1,36}")
class LiveWorkspaceContainerCheckTest {

    @Test
    void startContainerOfRealWorkspace() {
        String workspaceId = System.getProperty("securedev.live-workspace-id");
        String toolchainBins = System.getProperty("securedev.live-toolchain-bins", "");
        List<String> toolchainBinDirectories = toolchainBins.isBlank() ? List.of() : List.of(toolchainBins.split(","));
        WorkspaceRuntimeProperties workspaceRuntimeProperties = new WorkspaceRuntimeProperties(
                DockerTestSupport.dockerHost(), DockerTestSupport.BASE_IMAGE, "securedev-base-tauri:1", 1.0,
                2_147_483_648L, 256, Duration.ofMinutes(30), 3,
                "workspaces", "workspace-caches", "toolchain-store",
                List.of("git-workspace-stores", "git-mirrors"));
        WorkspaceContainerRuntime workspaceContainerRuntime = new DockerWorkspaceContainerRuntime(workspaceRuntimeProperties,
                // Deliberately the LIVE installation (run only by hand with -Dsecuredev.live-workspace-id=...).
                new RuntimeInstanceProperties(System.getProperty("securedev.live-instance-id", "local"), true));
        workspaceContainerRuntime.findWorkspaceContainers(1L, workspaceId)
                .forEach(summary -> workspaceContainerRuntime.removeContainer(summary.containerId()));

        WorkspaceContainerSpec workspaceContainerSpec = new WorkspaceContainerSpecFactoryImpl(workspaceRuntimeProperties, TestCompanies.runtimeFolders(workspaceRuntimeProperties))
                .createWorkspaceContainerSpec(new WorkspaceContainerRequest(1L, workspaceId,
                        Paths.get("workspaces", workspaceId), WorkspaceContainerImage.BASE,
                        Paths.get("toolchain-store", "linux-arm64"), toolchainBinDirectories));
        String containerId = workspaceContainerRuntime.createContainer(workspaceContainerSpec);
        workspaceContainerRuntime.startContainer(containerId);

        assertTrue(workspaceContainerRuntime.findContainer(containerId).orElseThrow().running());
        System.out.println("LIVE-CHECK container started: securedev-" + workspaceId);
    }
}
