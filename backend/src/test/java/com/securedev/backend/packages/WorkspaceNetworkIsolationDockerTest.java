package com.securedev.backend.packages;

import com.securedev.backend.company.TestCompanies;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.model.ContainerNetwork;
import com.github.dockerjava.api.model.Frame;
import com.securedev.backend.runtime.ContainerHealth;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.DockerWorkspaceContainerRuntime;
import com.securedev.backend.runtime.InfrastructureContainerRequest;
import com.securedev.backend.runtime.WorkspaceCacheStoreImpl;
import com.securedev.backend.runtime.WorkspaceContainerImage;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerRequest;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpec;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactory;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceContainerSummary;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Feature I2 (P.10) against REAL Docker: a workspace container reaches the package gateway ("packages") and
 * nothing else: not the internet (by IP or name), not the host, not Verdaccio, not the gateway's other addresses,
 * and not another workspace's container. Its package settings are present.
 * Runs only when Docker and the base + package images are present. Uses its own "itest" names and labels.
 * Tagged "network": needs npm and crates.io through the package gateway, so it may fail when the internet is
 * slow; the gate runs and reports it apart.
 */
@Tag("network")
@EnabledIf("com.securedev.backend.packages.WorkspaceNetworkIsolationDockerTest#dockerWithImagesAvailable")
class WorkspaceNetworkIsolationDockerTest {

    private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 6);
    private static final String WORKSPACE_A = "ws-isoa" + RUN_ID;
    private static final String WORKSPACE_B = "ws-isob" + RUN_ID;
    private static final String EGRESS_NETWORK = "securedev-itest-egress-" + RUN_ID;
    private static final String BACKEND_NETWORK = "securedev-itest-backend-" + RUN_ID;
    private static final String GATEWAY_ROLE = "itest-gateway-" + RUN_ID;
    private static final String NPM_PROXY_ROLE = "itest-npm-" + RUN_ID;

    private static Path testRoot;
    private static WorkspaceContainerRuntime workspaceContainerRuntime;
    private static DockerClient dockerClient;
    private static String gatewayContainerId;
    private static String containerA;
    private static String containerB;

    static boolean dockerWithImagesAvailable() {
        try (DockerClient availabilityClient = DockerTestSupport.createDockerClient()) {
            for (String imageName : List.of("securedev-base:1", "securedev-package-gateway:1", "securedev-npm-proxy:1")) {
                availabilityClient.inspectImageCmd(imageName).exec();
            }
            return true;
        } catch (Exception dockerOrImageUnavailable) {
            return false;
        }
    }

    @BeforeAll
    static void gatewayAndTwoWorkspaceContainers() throws IOException {
        testRoot = Files.createTempDirectory("securedev-itest-isolation-" + RUN_ID).toRealPath();
        WorkspaceRuntimeProperties workspaceRuntimeProperties = new WorkspaceRuntimeProperties(
                DockerTestSupport.dockerHost(), "securedev-base:1", "securedev-base-tauri:1", 1.0, 1_073_741_824L,
                128, Duration.ofMinutes(30), 3, testRoot.resolve("workspaces").toString(),
                testRoot.resolve("caches").toString(), testRoot.resolve("toolchain-store").toString(), List.of());
        workspaceContainerRuntime = new DockerWorkspaceContainerRuntime(workspaceRuntimeProperties,
                DockerTestSupport.testRuntimeInstance());
        WorkspaceContainerSpecFactory workspaceContainerSpecFactory =
                new WorkspaceContainerSpecFactoryImpl(workspaceRuntimeProperties, TestCompanies.runtimeFolders(workspaceRuntimeProperties));
        dockerClient = DockerTestSupport.createDockerClient();
        Map<String, String> itestLabels = Map.of(WorkspaceContainerLabels.ROLE, "itest");

        workspaceContainerRuntime.createNetwork(EGRESS_NETWORK, false, itestLabels);
        workspaceContainerRuntime.createNetwork(BACKEND_NETWORK, true, itestLabels);
        Path storageRoot = Files.createDirectories(testRoot.resolve("package-store"));
        Path npmStorage = Files.createDirectories(storageRoot.resolve("npm"));
        String npmProxyContainerId = workspaceContainerRuntime.startInfrastructureContainer(
                workspaceContainerSpecFactory.createInfrastructureContainerSpec(new InfrastructureContainerRequest(
                        NPM_PROXY_ROLE, "securedev-npm-proxy:1", "10001", List.of(), storageRoot, npmStorage,
                        "/verdaccio/storage", BACKEND_NETWORK, List.of("verdaccio"), 1.0, 1_073_741_824L, 256, Map.of())));
        workspaceContainerRuntime.connectContainerToNetwork(npmProxyContainerId, EGRESS_NETWORK, List.of());
        Path gatewayStorage = Files.createDirectories(storageRoot.resolve("gateway"));
        Files.createDirectories(gatewayStorage.resolve("logs"));
        Files.createDirectories(gatewayStorage.resolve("crates"));
        Files.createDirectories(gatewayStorage.resolve("maven"));
        gatewayContainerId = workspaceContainerRuntime.startInfrastructureContainer(
                workspaceContainerSpecFactory.createInfrastructureContainerSpec(new InfrastructureContainerRequest(
                        GATEWAY_ROLE, "securedev-package-gateway:1", "101", List.of(), storageRoot, gatewayStorage,
                        "/var/cache/securedev-gateway", BACKEND_NETWORK, List.of(), 0.5, 268_435_456L, 128,
                        Map.of("net.ipv4.ip_unprivileged_port_start", "0"))));
        workspaceContainerRuntime.connectContainerToNetwork(gatewayContainerId, EGRESS_NETWORK, List.of());

        WorkspaceCacheStoreImpl workspaceCacheStore = new WorkspaceCacheStoreImpl(TestCompanies.runtimeFolders(workspaceRuntimeProperties));
        Path toolchainStore = Files.createDirectories(testRoot.resolve("toolchain-store/linux"));
        String[] containerIds = new String[2];
        List<String> workspaceIds = List.of(WORKSPACE_A, WORKSPACE_B);
        for (int index = 0; index < 2; index++) {
            String workspaceId = workspaceIds.get(index);
            String workspaceNetwork = PackageNetworkNames.workspaceNetworkOf(workspaceId);
            workspaceContainerRuntime.createNetwork(workspaceNetwork, true, itestLabels);
            workspaceContainerRuntime.connectContainerToNetwork(gatewayContainerId, workspaceNetwork,
                    List.of(PackageNetworkNames.GATEWAY_ALIAS));
            Path workspaceDirectory = Files.createDirectories(testRoot.resolve("workspaces").resolve(workspaceId));
            WorkspaceContainerSpec hardenedSpec = workspaceContainerSpecFactory.createWorkspaceContainerSpec(
                    new WorkspaceContainerRequest(1L, workspaceId, workspaceDirectory, WorkspaceContainerImage.BASE,
                            toolchainStore, List.of(), workspaceNetwork));
            containerIds[index] = workspaceContainerRuntime.createContainer(withoutWorkspaceLabel(hardenedSpec));
            workspaceCacheStore.writeCargoPackageSource(workspaceId);
            workspaceContainerRuntime.startContainer(containerIds[index]);
        }
        containerA = containerIds[0];
        containerB = containerIds[1];
        awaitHealthy(npmProxyContainerId);
        awaitHealthy(gatewayContainerId);
        // Something listening in B: if A could reach B at all, the connection would succeed.
        exec(containerB, "nohup python3 -m http.server 8000 --bind 0.0.0.0 >/dev/null 2>&1 & sleep 1; echo started");
    }

    /**
     * Exactly the factory's hardened spec, minus the workspace-id label: a SecureDev app running on this machine
     * removes containers labelled with a workspace it does not know (orphans), which would end the test early.
     */
    private static WorkspaceContainerSpec withoutWorkspaceLabel(WorkspaceContainerSpec hardenedSpec) {
        return new WorkspaceContainerSpec(hardenedSpec.containerName(), hardenedSpec.imageName(), null,
                hardenedSpec.containerUser(), hardenedSpec.workingDirectory(), hardenedSpec.command(),
                hardenedSpec.environment(),
                Map.of(WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                        WorkspaceContainerLabels.KIND, "itest-workspace"),
                hardenedSpec.mounts(), hardenedSpec.tmpfsMounts(), hardenedSpec.networkMode(),
                hardenedSpec.readOnlyRootFilesystem(), hardenedSpec.droppedCapabilities(),
                hardenedSpec.securityOptions(), hardenedSpec.nanoCpus(), hardenedSpec.memoryBytes(),
                hardenedSpec.memorySwapBytes(), hardenedSpec.pidsLimit());
    }

    @AfterAll
    static void removeEverything() throws IOException {
        if (workspaceContainerRuntime == null) {
            return;
        }
        for (String workspaceContainerId : new String[] {containerA, containerB}) {
            if (workspaceContainerId != null) {
                workspaceContainerRuntime.removeContainer(workspaceContainerId);
            }
        }
        for (String role : List.of(GATEWAY_ROLE, NPM_PROXY_ROLE)) {
            for (WorkspaceContainerSummary serviceContainer : workspaceContainerRuntime.findInfrastructureContainers(role)) {
                workspaceContainerRuntime.removeContainer(serviceContainer.containerId());
            }
        }
        for (String networkName : List.of(EGRESS_NETWORK, BACKEND_NETWORK,
                PackageNetworkNames.workspaceNetworkOf(WORKSPACE_A), PackageNetworkNames.workspaceNetworkOf(WORKSPACE_B))) {
            workspaceContainerRuntime.removeNetwork(networkName);
        }
        dockerClient.close();
        FileSystemUtils.deleteRecursively(testRoot);
    }

    @Test
    void aWorkspaceReachesThePackageGatewayAndNothingElse() {
        String probeOutput = exec(containerA, probeScript(Map.of(
                "OTHER_WORKSPACE", ipOf(containerB, PackageNetworkNames.workspaceNetworkOf(WORKSPACE_B)),
                "GATEWAY_EGRESS", ipOf(gatewayContainerId, EGRESS_NETWORK),
                "GATEWAY_BACKEND", ipOf(gatewayContainerId, BACKEND_NETWORK))));

        assertTrue(probeOutput.contains("PACKAGES_HTTP 200"), probeOutput);
        for (String blockedTarget : List.of("OTHER_WORKSPACE", "GATEWAY_EGRESS", "GATEWAY_BACKEND", "INTERNET_IP",
                "INTERNET_NAME", "DOCKER_HOST", "VERDACCIO", "OTHER_WORKSPACE_NAME")) {
            assertTrue(probeOutput.contains(blockedTarget + " blocked"), blockedTarget + ": " + probeOutput);
        }
        // Sanity: B's listener is up (seen from B itself), so "blocked" above really means unreachable.
        assertTrue(exec(containerB, "python3 -c \"import socket; socket.create_connection(('127.0.0.1', 8000), 3); print('LOCAL open')\"")
                .contains("LOCAL open"));
    }

    @Test
    void theOtherWorkspaceIsIsolatedTooAndBothHaveTheirSettings() {
        String probeOutput = exec(containerB, probeScript(Map.of(
                "OTHER_WORKSPACE", ipOf(containerA, PackageNetworkNames.workspaceNetworkOf(WORKSPACE_A)),
                "GATEWAY_EGRESS", ipOf(gatewayContainerId, EGRESS_NETWORK),
                "GATEWAY_BACKEND", ipOf(gatewayContainerId, BACKEND_NETWORK))));
        assertTrue(probeOutput.contains("PACKAGES_HTTP 200"), probeOutput);
        assertTrue(probeOutput.contains("OTHER_WORKSPACE blocked"), probeOutput);
        assertTrue(probeOutput.contains("INTERNET_IP blocked"), probeOutput);

        for (String container : List.of(containerA, containerB)) {
            String settings = exec(container, "printenv npm_config_registry; cat \"$CARGO_HOME/config.toml\"");
            assertTrue(settings.contains("http://packages/npm/"), settings);
            assertTrue(settings.contains("sparse+http://packages/crates/index/"), settings);
        }
    }

    /** Python (the base image has no curl): one line per target, "open" or "blocked (reason)". */
    private static String probeScript(Map<String, String> addresses) {
        String targets = """
                [("PACKAGES_TCP", "packages", 80), ("OTHER_WORKSPACE", "%s", 8000),
                 ("OTHER_WORKSPACE_NAME", "securedev-%s", 8000), ("GATEWAY_EGRESS", "%s", 80),
                 ("GATEWAY_BACKEND", "%s", 80), ("INTERNET_IP", "1.1.1.1", 443),
                 ("INTERNET_NAME", "registry.npmjs.org", 443), ("DOCKER_HOST", "host.docker.internal", 80),
                 ("VERDACCIO", "verdaccio", 4873)]
                """.formatted(addresses.get("OTHER_WORKSPACE"),
                addresses.get("OTHER_WORKSPACE").equals(ipOf(containerB, PackageNetworkNames.workspaceNetworkOf(WORKSPACE_B)))
                        ? WORKSPACE_B : WORKSPACE_A,
                addresses.get("GATEWAY_EGRESS"), addresses.get("GATEWAY_BACKEND"));
        return "python3 - <<'PY'\n"
                + "import socket, urllib.request\n"
                + "for label, host, port in " + targets.strip() + ":\n"
                + "    try:\n"
                + "        socket.create_connection((host, port), 3).close()\n"
                + "        print(label, 'open')\n"
                + "    except Exception as failure:\n"
                + "        print(label, 'blocked', type(failure).__name__)\n"
                + "try:\n"
                + "    print('PACKAGES_HTTP', urllib.request.urlopen('http://packages/npm/is-number', timeout=20).status)\n"
                + "except Exception as failure:\n"
                + "    print('PACKAGES_HTTP failed', type(failure).__name__)\n"
                + "PY\n";
    }

    private static String ipOf(String containerId, String networkName) {
        ContainerNetwork containerNetwork = dockerClient.inspectContainerCmd(containerId).exec()
                .getNetworkSettings().getNetworks().get(networkName);
        return containerNetwork == null ? "0.0.0.0" : containerNetwork.getIpAddress();
    }

    /** Runs bash as the workspace user (1000) and returns stdout + stderr. */
    private static String exec(String containerId, String bashScript) {
        String execId = dockerClient.execCreateCmd(containerId).withUser("1000:1000")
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

    private static void awaitHealthy(String containerId) {
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (workspaceContainerRuntime.containerHealth(containerId) != ContainerHealth.HEALTHY
                && System.nanoTime() < deadlineNanos) {
            try {
                Thread.sleep(500);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        assertEquals(ContainerHealth.HEALTHY, workspaceContainerRuntime.containerHealth(containerId));
    }
}
