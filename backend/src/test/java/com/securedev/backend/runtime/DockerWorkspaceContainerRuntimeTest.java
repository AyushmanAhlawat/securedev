package com.securedev.backend.runtime;

import com.securedev.backend.company.TestCompanies;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.model.HostConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.util.FileSystemUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Feature I (I.4) against a real Docker daemon: create, start, interactive shell, stop, remove.
 * Skipped when Docker or the securedev-base:1 image is missing.
 */
@EnabledIf("com.securedev.backend.runtime.DockerTestSupport#dockerWithBaseImageAvailable")
class DockerWorkspaceContainerRuntimeTest {

    private Path testRootDirectory;
    private String workspaceId;
    private WorkspaceContainerSpecFactory workspaceContainerSpecFactory;
    private WorkspaceContainerRuntime workspaceContainerRuntime;
    private DockerClient dockerClient;

    @BeforeEach
    void setUp() throws IOException {
        // System temp folder (shared by Docker Desktop by default). Not target/: after "mvn clean" re-creates it,
        // Docker Desktop's file sharing can keep a stale view and refuse new bind mounts below it.
        testRootDirectory = Files.createTempDirectory("securedev-docker-runtime-test").toRealPath();
        workspaceId = "ws-dt" + UUID.randomUUID().toString().substring(0, 8);
        Files.createDirectories(testRootDirectory.resolve("workspaces").resolve(workspaceId));
        Files.writeString(testRootDirectory.resolve("workspaces").resolve(workspaceId).resolve("hello.txt"), "from-host\n");
        WorkspaceRuntimeProperties workspaceRuntimeProperties = new WorkspaceRuntimeProperties(
                DockerTestSupport.dockerHost(), DockerTestSupport.BASE_IMAGE, "securedev-base-tauri:1", 1.0,
                512L * 1024 * 1024, 64, Duration.ofMinutes(30), 3,
                testRootDirectory.resolve("workspaces").toString(), testRootDirectory.resolve("caches").toString(),
                testRootDirectory.resolve("toolchain-store").toString(),
                List.of(testRootDirectory.resolve("git-workspace-stores").toString()));
        workspaceContainerSpecFactory = new WorkspaceContainerSpecFactoryImpl(workspaceRuntimeProperties, TestCompanies.runtimeFolders(workspaceRuntimeProperties));
        workspaceContainerRuntime = new DockerWorkspaceContainerRuntime(workspaceRuntimeProperties,
                DockerTestSupport.testRuntimeInstance());
        dockerClient = DockerTestSupport.createDockerClient();
    }

    @AfterEach
    void tearDown() throws IOException {
        workspaceContainerRuntime.findWorkspaceContainers(1L, workspaceId)
                .forEach(summary -> workspaceContainerRuntime.removeContainer(summary.containerId()));
        dockerClient.close();
        FileSystemUtils.deleteRecursively(testRootDirectory);
    }

    @Test
    void containerRunsLockedDownAndTheShellWorks() throws Exception {
        String containerId = workspaceContainerRuntime.createContainer(workspaceContainerSpecFactory
                .createWorkspaceContainerSpec(new WorkspaceContainerRequest(1L, workspaceId,
                        testRootDirectory.resolve("workspaces").resolve(workspaceId), WorkspaceContainerImage.BASE,
                        testRootDirectory.resolve("toolchain-store").resolve("linux-test"), List.of())));
        workspaceContainerRuntime.startContainer(containerId);

        HostConfig hostConfig = dockerClient.inspectContainerCmd(containerId).exec().getHostConfig();
        assertEquals("none", hostConfig.getNetworkMode());
        assertTrue(hostConfig.getReadonlyRootfs());
        assertEquals(64L, hostConfig.getPidsLimit());
        assertEquals(hostConfig.getMemory(), hostConfig.getMemorySwap());
        InspectContainerResponse inspected = dockerClient.inspectContainerCmd(containerId).exec();
        assertEquals("1000:1000", inspected.getConfig().getUser());
        assertEquals(List.of(workspaceId), workspaceContainerRuntime.findWorkspaceContainers(1L, workspaceId).stream()
                .map(WorkspaceContainerSummary::workspaceId).toList());

        String shellOutput = runInShell(containerId, String.join("; ",
                "id -u", "cat /workspace/hello.txt", "echo from-shell > /workspace/made-in-shell.txt",
                "touch /root-write-test 2>/dev/null || echo ROOT-READ-ONLY",
                "touch /opt/securedev/toolchains/x 2>/dev/null || echo STORE-READ-ONLY",
                "test -e /var/run/docker.sock || echo NO-DOCKER-SOCKET",
                "command -v git curl wget ssh sudo || echo NO-FORBIDDEN-TOOLS",
                "echo SHELL-DONE") + "\nexit\n");

        assertTrue(shellOutput.contains("1000"));
        assertTrue(shellOutput.contains("from-host"));
        assertTrue(shellOutput.contains("ROOT-READ-ONLY"));
        assertTrue(shellOutput.contains("STORE-READ-ONLY"));
        assertTrue(shellOutput.contains("NO-DOCKER-SOCKET"));
        assertTrue(shellOutput.contains("NO-FORBIDDEN-TOOLS"));
        assertEquals("from-shell\n", Files.readString(
                testRootDirectory.resolve("workspaces").resolve(workspaceId).resolve("made-in-shell.txt")));

        workspaceContainerRuntime.stopContainer(containerId);
        assertFalse(workspaceContainerRuntime.findContainer(containerId).orElseThrow().running());
        workspaceContainerRuntime.removeContainer(containerId);
        assertTrue(workspaceContainerRuntime.findContainer(containerId).isEmpty());
    }

    @Test
    void containersWithoutTheSecureDevLabelAreNeverTouched() {
        String unlabelledContainerId = dockerClient.createContainerCmd(DockerTestSupport.BASE_IMAGE)
                .withName("securedev-unlabelled-test-" + workspaceId)
                .withNetworkDisabled(true)
                .withCmd("sleep", "60")
                .exec().getId();
        try {
            dockerClient.startContainerCmd(unlabelledContainerId).exec();

            assertTrue(workspaceContainerRuntime.findContainer(unlabelledContainerId).isEmpty());
            assertTrue(workspaceContainerRuntime.findManagedContainers().stream()
                    .noneMatch(summary -> summary.containerId().equals(unlabelledContainerId)));
            workspaceContainerRuntime.stopContainer(unlabelledContainerId);
            workspaceContainerRuntime.removeContainer(unlabelledContainerId);

            assertTrue(dockerClient.inspectContainerCmd(unlabelledContainerId).exec().getState().getRunning(),
                    "still running: SecureDev did not stop or remove it");
        } finally {
            dockerClient.removeContainerCmd(unlabelledContainerId).withForce(true).exec();
        }
    }

    private String runInShell(String containerId, String commands) throws InterruptedException {
        ByteArrayOutputStream collectedOutput = new ByteArrayOutputStream();
        CountDownLatch shellClosed = new CountDownLatch(1);
        WorkspaceShellSession shellSession = workspaceContainerRuntime.openInteractiveShell(containerId, 120, 40,
                new WorkspaceShellOutputListener() {
                    @Override
                    public void onShellOutput(byte[] outputBytes) {
                        synchronized (collectedOutput) {
                            collectedOutput.writeBytes(outputBytes);
                        }
                    }

                    @Override
                    public void onShellClosed() {
                        shellClosed.countDown();
                    }
                });
        shellSession.writeInput(commands.getBytes(StandardCharsets.UTF_8));
        assertTrue(shellClosed.await(30, TimeUnit.SECONDS), "shell exited");
        shellSession.close();
        synchronized (collectedOutput) {
            return collectedOutput.toString(StandardCharsets.UTF_8);
        }
    }

    /** Feature I3: the image's content id drives "recreate after a rebuild". */
    @Test
    void imageIdOfGivesTheContentIdOrEmpty() {
        assertTrue(workspaceContainerRuntime.imageIdOf(DockerTestSupport.BASE_IMAGE).orElseThrow().matches("sha256:[a-f0-9]{64}"));
        assertTrue(workspaceContainerRuntime.imageIdOf("securedev-no-such-image:0").isEmpty());
    }
}
