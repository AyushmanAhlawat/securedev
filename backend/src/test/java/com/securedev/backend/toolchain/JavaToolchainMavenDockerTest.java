package com.securedev.backend.toolchain;

import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.packages.PackageNetworkNames;
import com.securedev.backend.runtime.ContainerCommandResult;
import com.securedev.backend.runtime.ContainerHealth;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.DockerWorkspaceContainerRuntime;
import com.securedev.backend.runtime.InfrastructureContainerRequest;
import com.securedev.backend.runtime.WorkspaceContainerImage;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerRequest;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T-G1 against real Docker: the pinned JDK 21 and Maven are installed by the real installer in mise's locked mode
 * (a changed checksum is refused), a workspace container that reaches only the package gateway runs a tiny Maven
 * project's {@code mvn -q test} — dependencies through the gateway's Maven Central cache — and then again offline.
 * Tagged "network": it downloads the JDK, Maven and Maven Central artifacts.
 */
@Tag("network")
@EnabledIf("com.securedev.backend.toolchain.JavaToolchainMavenDockerTest#dockerWithImagesAvailable")
class JavaToolchainMavenDockerTest {

    private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 6);
    private static final String WORKSPACE_ID = "ws-itest-mvn" + RUN_ID;
    private static final String EGRESS_NETWORK = "securedev-itest-mvn-egress-" + RUN_ID;
    private static final String BACKEND_NETWORK = "securedev-itest-mvn-backend-" + RUN_ID;
    private static final String GATEWAY_ROLE = "itest-mvn-gateway-" + RUN_ID;
    private static final String POM = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>dev.securedev.itest</groupId>
              <artifactId>tiny</artifactId>
              <version>1.0</version>
              <properties>
                <maven.compiler.release>21</maven.compiler.release>
                <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
              </properties>
              <dependencies>
                <dependency>
                  <groupId>org.junit.jupiter</groupId>
                  <artifactId>junit-jupiter</artifactId>
                  <version>5.11.4</version>
                  <scope>test</scope>
                </dependency>
              </dependencies>
              <build>
                <plugins>
                  <plugin>
                    <groupId>org.apache.maven.plugins</groupId>
                    <artifactId>maven-surefire-plugin</artifactId>
                    <version>3.5.2</version>
                  </plugin>
                </plugins>
              </build>
            </project>
            """;

    private static Path testRoot;
    private static Path store;
    private static WorkspaceRuntimeProperties runtimeProperties;
    private static WorkspaceContainerRuntime runtime;
    private static WorkspaceContainerSpecFactoryImpl specFactory;
    private static final List<String> networks = new ArrayList<>();
    private static final List<String> containers = new ArrayList<>();

    static boolean dockerWithImagesAvailable() {
        try (var dockerClient = DockerTestSupport.createDockerClient()) {
            for (String image : List.of(DockerTestSupport.BASE_IMAGE, "securedev-installer:1", "securedev-package-gateway:1")) {
                dockerClient.inspectImageCmd(image).exec();
            }
            return true;
        } catch (Exception unavailable) {
            return false;
        }
    }

    @BeforeAll
    static void runtime() throws IOException {
        testRoot = Files.createTempDirectory("securedev-itest-java").toRealPath();
        store = Files.createDirectories(testRoot.resolve("toolchain-store/linux-test"));
        runtimeProperties = new WorkspaceRuntimeProperties(DockerTestSupport.dockerHost(), DockerTestSupport.BASE_IMAGE,
                "securedev-base-tauri:1", 2.0, 2L * 1024 * 1024 * 1024, 512, Duration.ofMinutes(30), 3,
                testRoot.resolve("workspaces").toString(), testRoot.resolve("caches").toString(),
                testRoot.resolve("toolchain-store").toString(), List.of());
        runtime = new DockerWorkspaceContainerRuntime(runtimeProperties, DockerTestSupport.testRuntimeInstance());
        specFactory = new WorkspaceContainerSpecFactoryImpl(runtimeProperties, TestCompanies.runtimeFolders(runtimeProperties));
    }

    @AfterAll
    static void removeEverything() throws IOException {
        if (runtime != null) {
            containers.forEach(runtime::removeContainer);
            runtime.findInfrastructureContainers(GATEWAY_ROLE).forEach(summary -> runtime.removeContainer(summary.containerId()));
            networks.forEach(runtime::removeNetwork);
        }
        if (testRoot != null) {
            FileSystemUtils.deleteRecursively(testRoot);
        }
    }

    @Test
    void aTinyMavenProjectsTestsPassThroughTheGatewayAndThenOffline() throws IOException {
        PinnedToolchainsImpl pinned = new PinnedToolchainsImpl();
        MiseInstallerRunnerImpl installer = installerWith(pinned);
        // A changed checksum is refused (Maven: the small download).
        String tamperedLock = pinned.findByRequestedVersion("maven", "3.9").orElseThrow().lockEntry()
                .replaceAll("sha512:[0-9a-f]{128}", "sha512:" + "0".repeat(128));
        MiseInstallerRunnerImpl tamperedInstaller = installerWith(new PinnedToolchainsImpl("lockfile_version = 3\n\n" + tamperedLock));
        assertThrows(ToolchainInstallerException.class, () -> install(tamperedInstaller, "maven", "3.9.16"));

        String javaVersion = installer.resolveExactVersion("java", "21");
        assertEquals("21.0.13", javaVersion);
        install(installer, "java", javaVersion);
        install(installer, "maven", installer.resolveExactVersion("maven", "3.9"));
        assertTrue(Files.readString(store.resolve("maven/3.9.16/conf/settings.xml")).contains("http://packages/maven2"));

        Path workTree = Files.createDirectories(testRoot.resolve("workspaces").resolve(WORKSPACE_ID));
        Files.writeString(workTree.resolve("pom.xml"), POM);
        Path testFolder = Files.createDirectories(workTree.resolve("src/test/java/tiny"));
        Files.writeString(testFolder.resolve("TinyTest.java"), """
                package tiny;
                class TinyTest {
                    @org.junit.jupiter.api.Test
                    void adds() { org.junit.jupiter.api.Assertions.assertEquals(4, 2 + 2); }
                }
                """);
        String workspaceNetwork = startGatewayWithAWorkspaceNetwork();
        Files.createDirectories(testRoot.resolve("caches").resolve(WORKSPACE_ID));
        String containerId = runtime.createContainer(specFactory.createWorkspaceContainerSpec(new WorkspaceContainerRequest(
                1L, WORKSPACE_ID, workTree, WorkspaceContainerImage.BASE, store,
                List.of("/opt/securedev/toolchains/java/21.0.13/bin", "/opt/securedev/toolchains/maven/3.9.16/bin"),
                workspaceNetwork)));
        containers.add(containerId);
        runtime.startContainer(containerId);

        ContainerCommandResult throughGateway = mavenTest(containerId, "mvn -q -B test");
        assertEquals(0, throughGateway.exitCode(), throughGateway.output());
        ContainerCommandResult offline = mavenTest(containerId, "mvn -q -B -o test");
        assertEquals(0, offline.exitCode(), offline.output());
        ContainerCommandResult javaHome = mavenTest(containerId, "test \"$JAVA_HOME\" = /opt/securedev/toolchains/java/21.0.13 && java -version");
        assertEquals(0, javaHome.exitCode(), javaHome.output());

        String accessLog = Files.readString(testRoot.resolve("package-store/gateway/logs/access.log"));
        assertTrue(accessLog.contains("\"path\":\"/maven2/org/junit/jupiter/junit-jupiter-api/5.11.4/junit-jupiter-api-5.11.4.jar\""),
                "Maven Central through the gateway only");
        assertFalse(accessLog.contains("\"method\":\"PUT\""));
    }

    private MiseInstallerRunnerImpl installerWith(PinnedToolchains pinnedToolchains) {
        return new MiseInstallerRunnerImpl(specFactory, runtime, new ToolchainProperties(
                testRoot.resolve("toolchain-store").toString(), "securedev-installer:1",
                Map.of("java", List.of("17", "21"), "maven", List.of("3.9")), Duration.ofDays(30), 1, 5,
                Duration.ofMinutes(15), false), pinnedToolchains);
    }

    /** Staging inside the store root, locked mise install, then the finished folder moved to tool/version. */
    private void install(MiseInstallerRunnerImpl installer, String tool, String exactVersion) throws IOException {
        Path staging = Files.createDirectories(testRoot.resolve("toolchain-store").resolve(".staging-" + UUID.randomUUID()));
        try {
            installer.installIntoStaging(tool, exactVersion, staging);
            Path finished = installer.finishInstalledVersionDirectory(tool, exactVersion, staging);
            Files.createDirectories(store.resolve(tool));
            Files.move(finished, store.resolve(tool).resolve(exactVersion));
        } finally {
            FileSystemUtils.deleteRecursively(staging);
        }
    }

    private static ContainerCommandResult mavenTest(String containerId, String command) {
        return runtime.runCommandInContainer(containerId, "1000:1000", "/workspace", List.of("bash", "-lc", command),
                Duration.ofMinutes(10), 64 * 1024);
    }

    /** The real gateway image (storage = this test's folder) and the workspace's own internal network with it. */
    private static String startGatewayWithAWorkspaceNetwork() throws IOException {
        Map<String, String> itestLabels = Map.of(WorkspaceContainerLabels.ROLE, "itest");
        runtime.createNetwork(EGRESS_NETWORK, false, itestLabels);
        networks.add(EGRESS_NETWORK);
        runtime.createNetwork(BACKEND_NETWORK, true, itestLabels);
        networks.add(BACKEND_NETWORK);
        Path storageRoot = Files.createDirectories(testRoot.resolve("package-store"));
        Path gatewayStorage = Files.createDirectories(storageRoot.resolve("gateway"));
        for (String folder : List.of("logs", "crates", "maven")) {
            Files.createDirectories(gatewayStorage.resolve(folder));
        }
        String gatewayId = runtime.startInfrastructureContainer(specFactory.createInfrastructureContainerSpec(
                new InfrastructureContainerRequest(GATEWAY_ROLE, "securedev-package-gateway:1", "101", List.of(), storageRoot,
                        gatewayStorage, "/var/cache/securedev-gateway", BACKEND_NETWORK, List.of(), 1.0, 268_435_456L, 256,
                        Map.of("net.ipv4.ip_unprivileged_port_start", "0"))));
        runtime.connectContainerToNetwork(gatewayId, EGRESS_NETWORK, List.of());
        String workspaceNetwork = PackageNetworkNames.workspaceNetworkOf(WORKSPACE_ID);
        runtime.createNetwork(workspaceNetwork, true, Map.of(WorkspaceContainerLabels.ROLE, PackageNetworkNames.WORKSPACE_NETWORK_ROLE,
                WorkspaceContainerLabels.WORKSPACE_ID, WORKSPACE_ID, WorkspaceContainerLabels.COMPANY, "1"));
        networks.add(workspaceNetwork);
        runtime.connectContainerToNetwork(gatewayId, workspaceNetwork, List.of(PackageNetworkNames.GATEWAY_ALIAS));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (runtime.containerHealth(gatewayId) != ContainerHealth.HEALTHY && System.nanoTime() < deadline) {
            try {
                Thread.sleep(500);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        assertEquals(ContainerHealth.HEALTHY, runtime.containerHealth(gatewayId));
        return workspaceNetwork;
    }
}
