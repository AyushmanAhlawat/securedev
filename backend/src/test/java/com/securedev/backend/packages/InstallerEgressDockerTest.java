package com.securedev.backend.packages;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.core.command.WaitContainerResultCallback;
import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.runtime.ContainerHealth;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.DockerWorkspaceContainerRuntime;
import com.securedev.backend.runtime.InfrastructureContainerRequest;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import com.securedev.backend.toolchain.MiseInstallerRunnerImpl;
import com.securedev.backend.toolchain.PinnedToolchainsImpl;
import com.securedev.backend.toolchain.ToolchainProperties;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * J1.8 against real Docker: with the installer egress restricted, a real mise install reaches its download hosts
 * through the package gateway's SNI pass-through, any other host is unreachable, and a workspace network cannot use
 * the gateway's port 443 at all. Tagged "network": it downloads node.
 */
@Tag("network")
@EnabledIf("com.securedev.backend.packages.InstallerEgressDockerTest#dockerWithImagesAvailable")
class InstallerEgressDockerTest {

    private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 6);
    private static final String EGRESS_NETWORK = "securedev-itest-iegress-" + RUN_ID;
    private static final String INSTALLER_NETWORK = "securedev-installer-egress-itest-" + RUN_ID;
    private static final String WORKSPACE_NETWORK = "securedev-ws-itest-ie" + RUN_ID;
    private static final String GATEWAY_ROLE = "itest-ie-gateway-" + RUN_ID;

    private static Path testRoot;
    private static WorkspaceRuntimeProperties runtimeProperties;
    private static WorkspaceContainerRuntime runtime;
    private static WorkspaceContainerSpecFactoryImpl specFactory;
    private static InstallerEgressImpl installerEgress;
    private static String gatewayId;
    private static final List<String> networks = new ArrayList<>();

    static boolean dockerWithImagesAvailable() {
        try (DockerClient dockerClient = DockerTestSupport.createDockerClient()) {
            for (String image : List.of("securedev-installer:1", "securedev-package-gateway:1")) {
                dockerClient.inspectImageCmd(image).exec();
            }
            return true;
        } catch (Exception unavailable) {
            return false;
        }
    }

    @BeforeAll
    static void gatewayWithTheInstallerRoute() throws IOException {
        testRoot = Files.createTempDirectory("securedev-itest-iegress").toRealPath();
        Files.createDirectories(testRoot.resolve("toolchain-store"));
        runtimeProperties = new WorkspaceRuntimeProperties(DockerTestSupport.dockerHost(), DockerTestSupport.BASE_IMAGE,
                "securedev-base-tauri:1", 1.0, 1024L * 1024 * 1024, 256, Duration.ofMinutes(30), 3,
                testRoot.resolve("workspaces").toString(), testRoot.resolve("caches").toString(),
                testRoot.resolve("toolchain-store").toString(), List.of());
        runtime = new DockerWorkspaceContainerRuntime(runtimeProperties, DockerTestSupport.testRuntimeInstance());
        specFactory = new WorkspaceContainerSpecFactoryImpl(runtimeProperties, TestCompanies.runtimeFolders(runtimeProperties));
        installerEgress = new InstallerEgressImpl(new InstallerEgressProperties(true, defaultHosts()),
                runtime, INSTALLER_NETWORK, GATEWAY_ROLE);

        runtime.createNetwork(EGRESS_NETWORK, false, Map.of(WorkspaceContainerLabels.ROLE, "itest"));
        networks.add(EGRESS_NETWORK);
        networks.add(INSTALLER_NETWORK);
        Path storageRoot = Files.createDirectories(testRoot.resolve("package-store"));
        Path gatewayStorage = Files.createDirectories(storageRoot.resolve("gateway"));
        for (String folder : List.of("logs", "crates", "maven")) {
            Files.createDirectories(gatewayStorage.resolve(folder));
        }
        installerEgress.prepare(gatewayStorage);
        gatewayId = runtime.startInfrastructureContainer(specFactory.createInfrastructureContainerSpec(
                new InfrastructureContainerRequest(GATEWAY_ROLE, "securedev-package-gateway:1", "101", List.of(), storageRoot,
                        gatewayStorage, "/var/cache/securedev-gateway", EGRESS_NETWORK, List.of(), 1.0, 268_435_456L, 256,
                        Map.of("net.ipv4.ip_unprivileged_port_start", "0"))));
        installerEgress.attach(gatewayId);
        runtime.createNetwork(WORKSPACE_NETWORK, true, Map.of(WorkspaceContainerLabels.ROLE, "itest"));
        networks.add(WORKSPACE_NETWORK);
        runtime.connectContainerToNetwork(gatewayId, WORKSPACE_NETWORK, List.of("packages"));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (runtime.containerHealth(gatewayId) != ContainerHealth.HEALTHY && System.nanoTime() < deadline) {
            sleep();
        }
        assertEquals(ContainerHealth.HEALTHY, runtime.containerHealth(gatewayId));
    }

    @AfterAll
    static void removeEverything() throws IOException {
        if (runtime != null) {
            if (gatewayId != null) {
                runtime.removeContainer(gatewayId);
            }
            networks.forEach(runtime::removeNetwork);
        }
        if (testRoot != null) {
            FileSystemUtils.deleteRecursively(testRoot);
        }
    }

    @Test
    void aRealInstallGoesThroughOnlyTheAllowedHosts() throws IOException {
        InstallerEgress.Route route = installerEgress.route().orElseThrow();
        assertEquals(INSTALLER_NETWORK, route.networkName());

        MiseInstallerRunnerImpl installer = new MiseInstallerRunnerImpl(specFactory, runtime, new ToolchainProperties(
                testRoot.resolve("toolchain-store").toString(), "securedev-installer:1", Map.of("node", List.of("22")),
                Duration.ofDays(30), 1, 5, Duration.ofMinutes(10), false), new PinnedToolchainsImpl(), installerEgress);
        String exactVersion = installer.resolveExactVersion("node", "22");
        Path staging = Files.createDirectories(testRoot.resolve("toolchain-store").resolve(".staging-" + RUN_ID));
        installer.installIntoStaging("node", exactVersion, staging);
        assertTrue(Files.isRegularFile(installer.finishInstalledVersionDirectory("node", exactVersion, staging).resolve("bin/node")));

        String fromInstallerNetwork = curl(INSTALLER_NETWORK, route.extraHosts(), """
                printf 'ALLOWED %s\\n' "$(curl -s -o /dev/null -m 20 -w '%{http_code}' https://nodejs.org/dist/index.json)"
                printf 'OTHER %s\\n' "$(curl -s -o /dev/null -m 10 -w '%{http_code}' https://example.com/ || echo fail)"
                printf 'DIRECT %s\\n' "$(curl -s -o /dev/null -m 10 -w '%{http_code}' --resolve example.com:443:93.184.215.14 https://example.com/ || echo fail)"
                """);
        assertTrue(fromInstallerNetwork.contains("ALLOWED 200"), fromInstallerNetwork);
        assertTrue(fromInstallerNetwork.contains("OTHER 000") || fromInstallerNetwork.contains("OTHER fail"), fromInstallerNetwork);
        assertTrue(fromInstallerNetwork.contains("DIRECT 000") || fromInstallerNetwork.contains("DIRECT fail"), fromInstallerNetwork);

        // A workspace network also reaches the gateway, but never its installer route.
        String fromWorkspace = curl(WORKSPACE_NETWORK, List.of(), """
                printf 'WORKSPACE %s\\n' "$(curl -s -o /dev/null -m 10 -w '%{http_code}' --resolve nodejs.org:443:$(getent hosts packages | cut -d' ' -f1) https://nodejs.org/ || echo fail)"
                """);
        assertTrue(fromWorkspace.contains("WORKSPACE 000") || fromWorkspace.contains("WORKSPACE fail"), fromWorkspace);
    }

    private static List<String> defaultHosts() {
        return List.of("nodejs.org", "github.com", "api.github.com", "codeload.github.com", "objects.githubusercontent.com",
                "release-assets.githubusercontent.com", "raw.githubusercontent.com", "mise-versions.jdx.dev",
                "mise-java.jdx.dev", "static.rust-lang.org", "archive.apache.org", "registry.npmjs.org");
    }

    /** A throwaway curl client (installer image) on {@code network} with these host entries. */
    private static String curl(String network, List<String> extraHosts, String script) {
        try (DockerClient dockerClient = DockerTestSupport.createDockerClient()) {
            String clientId = dockerClient.createContainerCmd("securedev-installer:1")
                    .withName("securedev-itest-client-" + UUID.randomUUID().toString().substring(0, 8))
                    .withUser("1000:1000").withEntrypoint("sh", "-c").withCmd(script)
                    .withLabels(Map.of(WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                            WorkspaceContainerLabels.KIND, "itest-client"))
                    .withHostConfig(HostConfig.newHostConfig().withNetworkMode(network)
                            .withExtraHosts(extraHosts.toArray(String[]::new)))
                    .exec().getId();
            try {
                dockerClient.startContainerCmd(clientId).exec();
                dockerClient.waitContainerCmd(clientId).exec(new WaitContainerResultCallback()).awaitStatusCode(120, TimeUnit.SECONDS);
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                dockerClient.logContainerCmd(clientId).withStdOut(true).withStdErr(false).withTailAll()
                        .exec(new ResultCallback.Adapter<Frame>() {
                            @Override
                            public void onNext(Frame frame) {
                                synchronized (output) {
                                    output.writeBytes(frame.getPayload());
                                }
                            }
                        }).awaitCompletion(30, TimeUnit.SECONDS);
                synchronized (output) {
                    return output.toString(StandardCharsets.UTF_8);
                }
            } finally {
                dockerClient.removeContainerCmd(clientId).withForce(true).exec();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        } catch (IOException closeFailure) {
            throw new IllegalStateException(closeFailure);
        }
    }

    private static void sleep() {
        try {
            Thread.sleep(500);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
