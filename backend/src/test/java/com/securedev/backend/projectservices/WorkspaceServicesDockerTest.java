package com.securedev.backend.projectservices;

import com.securedev.backend.company.CompanyFolders;
import com.securedev.backend.company.TestCompanies;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.model.Frame;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.DockerWorkspaceContainerRuntime;
import com.securedev.backend.runtime.ServiceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceContainerImage;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerRequest;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import com.securedev.backend.runtime.WorkspaceServiceContainerSummary;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.util.FileSystemUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Feature I3 (S.10) against REAL Docker with the real, digest-pinned mongo:7 and redis:7: services are reachable on
 * the workspace's localhost, have no internet, cannot be reached from another workspace, run locked down with
 * limits, and their data is deleted with the workspace. Own instance id; nothing live is touched.
 */
@EnabledIf("com.securedev.backend.runtime.DockerTestSupport#dockerWithBaseImageAvailable")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class WorkspaceServicesDockerTest {

    private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 6);
    private static final String WORKSPACE_A = "ws-sva" + RUN_ID;
    private static final String WORKSPACE_B = "ws-svb" + RUN_ID;
    private static final Long PROJECT_ID = 42L;
    /** Same digests as application.properties (the approved list). */
    private static final Map<String, ProjectServicesProperties.ApprovedServiceImage> APPROVED_IMAGES = Map.of(
            "mongo:7", new ProjectServicesProperties.ApprovedServiceImage(
                    "sha256:2e7d41a1f44c2298ee549ab9be485f1e09fc80864b39d55b2a738d7bd8651208", 27017, "999:999",
                    "/data/db", List.of("/data/configdb", "/tmp"), List.of("mongod", "--bind_ip", "127.0.0.1"),
                    "/docker-entrypoint-initdb.d"),
            "redis:7", new ProjectServicesProperties.ApprovedServiceImage(
                    "sha256:19f8c410eb398a34e767a57c9fd37cb9fb6e8c7b34439db8e8b856d861c10669", 6379, "999:999",
                    "/data", List.of("/tmp"), List.of("redis-server", "--bind", "127.0.0.1"), null));

    private static Path testRoot;
    private static WorkspaceContainerRuntime workspaceContainerRuntime;
    private static WorkspaceServicesRunnerImpl workspaceServicesRunner;
    private static DockerClient dockerClient;
    private static String workspaceContainerA;
    private static String workspaceContainerB;

    @BeforeAll
    static void twoWorkspacesAndServicesForTheFirst() throws IOException {
        testRoot = Files.createTempDirectory("securedev-itest-services-" + RUN_ID).toRealPath();
        WorkspaceRuntimeProperties workspaceRuntimeProperties = new WorkspaceRuntimeProperties(
                DockerTestSupport.dockerHost(), "securedev-base:1", "securedev-base-tauri:1", 1.0, 1_073_741_824L, 128,
                Duration.ofMinutes(30), 3, testRoot.resolve("workspaces").toString(), testRoot.resolve("caches").toString(),
                testRoot.resolve("toolchain-store").toString(), List.of());
        workspaceContainerRuntime = new DockerWorkspaceContainerRuntime(workspaceRuntimeProperties,
                DockerTestSupport.testRuntimeInstance());
        dockerClient = DockerTestSupport.createDockerClient();
        WorkspaceContainerSpecFactoryImpl workspaceContainerSpecFactory = new WorkspaceContainerSpecFactoryImpl(workspaceRuntimeProperties, TestCompanies.runtimeFolders(workspaceRuntimeProperties));
        Path toolchainStore = Files.createDirectories(testRoot.resolve("toolchain-store/linux"));
        String[] containerIds = new String[2];
        List<String> workspaceIds = List.of(WORKSPACE_A, WORKSPACE_B);
        for (int index = 0; index < 2; index++) {
            String workspaceId = workspaceIds.get(index);
            String workspaceNetwork = "securedev-" + workspaceId;
            workspaceContainerRuntime.createNetwork(workspaceNetwork, true, Map.of(WorkspaceContainerLabels.ROLE, "itest"));
            Path workspaceDirectory = Files.createDirectories(testRoot.resolve("workspaces").resolve(workspaceId));
            containerIds[index] = workspaceContainerRuntime.createContainer(workspaceContainerSpecFactory
                    .createWorkspaceContainerSpec(new WorkspaceContainerRequest(1L, workspaceId, workspaceDirectory,
                            WorkspaceContainerImage.BASE, toolchainStore, List.of(), workspaceNetwork)));
            workspaceContainerRuntime.startContainer(containerIds[index]);
        }
        workspaceContainerA = containerIds[0];
        workspaceContainerB = containerIds[1];

        ProjectServicesService projectServicesService = mock(ProjectServicesService.class);
        when(projectServicesService.findConfirmedProjectServices(PROJECT_ID)).thenReturn(Optional.of(
                new ConfirmedProjectServices(PROJECT_ID, 1, new ProjectServicesDefinition(List.of(
                        new ProjectServicesDefinition.ProjectServiceEntry("mongo:7", "mongo", Map.of(), null),
                        new ProjectServicesDefinition.ProjectServiceEntry("redis:7", "cache", Map.of(), null)),
                        Map.of(), List.of(), Map.of()))));
        workspaceServicesRunner = new WorkspaceServicesRunnerImpl(projectServicesService,
                new ProjectServicesProperties(APPROVED_IMAGES, 4, 50, 20, 10, Duration.ofMinutes(15), 262_144,
                        testRoot.resolve("service-data").toString(), 0.5, 536_870_912L, 128, false, false),
                new ServiceContainerSpecFactoryImpl(workspaceRuntimeProperties), workspaceContainerRuntime, new com.securedev.backend.projectservices.InMemoryWorkspaceServiceFailureStore(),
                TestCompanies.mappedFolders(java.util.Map.of(CompanyFolders.SERVICE_DATA,
                        java.nio.file.Path.of(testRoot.resolve("service-data").toString()))), TestCompanies.fixedContext(1L));
        assertEquals(2, workspaceServicesRunner.ensureWorkspaceServicesRunning(WORKSPACE_A, PROJECT_ID,
                workspaceContainerA, testRoot.resolve("workspaces").resolve(WORKSPACE_A)));
    }

    @AfterAll
    static void removeEverything() throws IOException {
        if (workspaceContainerRuntime == null) {
            return;
        }
        workspaceServicesRunner.removeWorkspaceServices(WORKSPACE_A);
        for (String containerId : new String[] {workspaceContainerA, workspaceContainerB}) {
            if (containerId != null) {
                workspaceContainerRuntime.removeContainer(containerId);
            }
        }
        for (String workspaceId : List.of(WORKSPACE_A, WORKSPACE_B)) {
            workspaceContainerRuntime.removeNetwork("securedev-" + workspaceId);
        }
        dockerClient.close();
        FileSystemUtils.deleteRecursively(testRoot);
    }

    @Test
    @Order(1)
    void servicesAreReachableOnTheWorkspacesLocalhost() {
        String output = exec(workspaceContainerA, "1000:1000", pythonProbe("""
                import socket, time
                def wait_open(port):
                    for _ in range(120):
                        try:
                            return socket.create_connection(("127.0.0.1", port), 2)
                        except OSError:
                            time.sleep(0.5)
                    return None
                redis = wait_open(6379)
                redis.sendall(b"PING\\r\\n")
                print("REDIS", redis.recv(64).decode().strip())
                print("MONGO", "open" if wait_open(27017) else "closed")
                """));
        assertTrue(output.contains("REDIS +PONG"), output);
        assertTrue(output.contains("MONGO open"), output);
    }

    @Test
    @Order(2)
    void servicesHaveNoInternetAndAreUnreachableFromAnotherWorkspace() {
        String serviceIp = ipOf(workspaceContainerA, "securedev-" + WORKSPACE_A);
        String fromServiceNamespace = exec(serviceIdOf("cache"), "999:999",
                "for target in 1.1.1.1/443 8.8.8.8/53; do (timeout 3 bash -c \"exec 3<>/dev/tcp/${target}\" "
                        + "&& echo \"$target OPEN\") || echo \"$target blocked\"; done");
        assertTrue(fromServiceNamespace.contains("1.1.1.1/443 blocked"), fromServiceNamespace);
        assertTrue(fromServiceNamespace.contains("8.8.8.8/53 blocked"), fromServiceNamespace);

        String fromOtherWorkspace = exec(workspaceContainerB, "1000:1000", pythonProbe("""
                import socket
                for label, host, port in [("A_REDIS", "%s", 6379), ("A_MONGO", "%s", 27017),
                                          ("OWN_REDIS", "127.0.0.1", 6379)]:
                    try:
                        socket.create_connection((host, port), 3).close(); print(label, "OPEN")
                    except OSError as failure:
                        print(label, "blocked")
                """.formatted(serviceIp, serviceIp)));
        assertTrue(fromOtherWorkspace.contains("A_REDIS blocked"), fromOtherWorkspace);
        assertTrue(fromOtherWorkspace.contains("A_MONGO blocked"), fromOtherWorkspace);
        assertTrue(fromOtherWorkspace.contains("OWN_REDIS blocked"), "services are per workspace: " + fromOtherWorkspace);
    }

    @Test
    @Order(3)
    void servicesRunLockedDownWithLimits() {
        for (String alias : List.of("cache", "mongo")) {
            InspectContainerResponse inspected = dockerClient.inspectContainerCmd(serviceIdOf(alias)).exec();
            assertEquals("999:999", inspected.getConfig().getUser(), alias);
            assertEquals("container:" + workspaceContainerA, inspected.getHostConfig().getNetworkMode(), alias);
            assertTrue(Boolean.TRUE.equals(inspected.getHostConfig().getReadonlyRootfs()), alias);
            assertFalse(Boolean.TRUE.equals(inspected.getHostConfig().getPrivileged()), alias);
            assertEquals("[ALL]", java.util.Arrays.toString(inspected.getHostConfig().getCapDrop()), alias);
            assertEquals(List.of("no-new-privileges:true"), inspected.getHostConfig().getSecurityOpts(), alias);
            assertEquals(536_870_912L, inspected.getHostConfig().getMemory(), alias);
            assertEquals(536_870_912L, inspected.getHostConfig().getMemorySwap(), alias);
            assertEquals(500_000_000L, inspected.getHostConfig().getNanoCPUs(), alias);
            assertEquals(128L, inspected.getHostConfig().getPidsLimit(), alias);
            assertTrue(inspected.getHostConfig().getPortBindings() == null
                    || inspected.getHostConfig().getPortBindings().getBindings().isEmpty(), "no published ports");
            assertNotNull(inspected.getConfig().getLabels().get("securedev.instance"), "this run's instance label");
        }
    }

    @Test
    @Order(4)
    void serviceDataIsPrivateAndDeletedWithTheWorkspace() throws IOException {
        exec(serviceIdOf("cache"), "999:999", "redis-cli SAVE");
        Path redisData = testRoot.resolve("service-data").resolve(WORKSPACE_A).resolve("cache");
        assertTrue(Files.exists(redisData.resolve("dump.rdb")), "redis wrote into its private folder");

        workspaceServicesRunner.removeWorkspaceServices(WORKSPACE_A);
        assertTrue(workspaceContainerRuntime.findWorkspaceServiceContainers(1L, WORKSPACE_A).isEmpty());
        assertTrue(workspaceServicesRunner.deleteWorkspaceServiceData(WORKSPACE_A));
        assertFalse(Files.exists(testRoot.resolve("service-data").resolve(WORKSPACE_A)));
    }

    /** S.11: the setup runner's command execution: time limit enforced inside the container, output capped, exit code. */
    @Test
    @Order(5)
    void commandsRunAsDevWithARealTimeLimitAndACappedOutput() {
        long startNanos = System.nanoTime();
        var hung = workspaceContainerRuntime.runCommandInContainer(workspaceContainerB, "1000:1000", "/workspace",
                List.of("bash", "-lc", "echo started; sleep 120"), Duration.ofSeconds(3), 10_000);
        long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - startNanos);
        assertTrue(hung.timedOut(), hung.toString());
        assertTrue(seconds < 20, "ended by the limit, not after 120s: " + seconds + "s");
        assertTrue(hung.output().contains("started"));

        var chatty = workspaceContainerRuntime.runCommandInContainer(workspaceContainerB, "1000:1000", "/workspace",
                List.of("bash", "-lc", "id -u; yes x | head -c 50000"), Duration.ofSeconds(30), 100);
        assertTrue(chatty.outputTruncated());
        assertTrue(chatty.output().getBytes(StandardCharsets.UTF_8).length <= 100);
        assertTrue(chatty.output().startsWith("1000\n"), "runs as dev: " + chatty.output());

        var failing = workspaceContainerRuntime.runCommandInContainer(workspaceContainerB, "1000:1000", "/workspace",
                List.of("bash", "-lc", "exit 7"), Duration.ofSeconds(30), 100);
        assertEquals(7, failing.exitCode());
        assertFalse(failing.timedOut());
    }

    // ---------- helpers ----------

    private static String serviceIdOf(String alias) {
        return workspaceContainerRuntime.findWorkspaceServiceContainers(1L, WORKSPACE_A).stream()
                .filter(service -> alias.equals(service.alias()))
                .map(WorkspaceServiceContainerSummary::containerId)
                .findFirst().orElseThrow();
    }

    private static String pythonProbe(String pythonScript) {
        return "python3 - <<'PY'\n" + pythonScript + "PY\n";
    }

    private static String ipOf(String containerId, String networkName) {
        return dockerClient.inspectContainerCmd(containerId).exec().getNetworkSettings().getNetworks()
                .get(networkName).getIpAddress();
    }

    private static String exec(String containerId, String user, String bashScript) {
        String execId = dockerClient.execCreateCmd(containerId).withUser(user)
                .withAttachStdout(true).withAttachStderr(true)
                .withCmd("bash", "-c", bashScript).exec().getId();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            dockerClient.execStartCmd(execId).exec(new ResultCallback.Adapter<Frame>() {
                @Override
                public void onNext(Frame frame) {
                    synchronized (output) {
                        output.writeBytes(frame.getPayload());
                    }
                }
            }).awaitCompletion(120, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        synchronized (output) {
            return output.toString(StandardCharsets.UTF_8);
        }
    }
}
