package com.securedev.backend.packages;

import com.securedev.backend.company.TestCompanies;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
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
import java.nio.file.Paths;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Feature I2 (P.14 + the fail-fast fix) against REAL Docker with the REAL toolchains of this machine's store
 * (node, pnpm, rust; mounted read-only): npm installs through the gateway, an install from a non-registry URL
 * fails within seconds with a clear error, and cargo fetches and builds a crate through the crates cache.
 * Runs only when Docker, the images and those toolchains are present. Uses its own "itest" names.
 * Tagged "network": needs npm and crates.io through the package gateway, so it may fail when the internet is
 * slow; the gate runs and reports it apart.
 */
@Tag("network")
@EnabledIf("com.securedev.backend.packages.WorkspaceToolchainPackagesDockerTest#dockerImagesAndToolchainsAvailable")
class WorkspaceToolchainPackagesDockerTest {

    private static final Path TOOLCHAIN_STORE_ROOT = Paths.get("toolchain-store").toAbsolutePath().normalize();
    private static final String ARCHITECTURE_FOLDER = "linux-arm64";
    private static final List<String> TOOLCHAIN_BIN_DIRECTORIES = List.of(
            "/opt/securedev/toolchains/node/22.24.0/bin", "/opt/securedev/toolchains/pnpm/9.15.9",
            "/opt/securedev/toolchains/rust/1.100.1/bin");
    private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 6);
    private static final String WORKSPACE_ID = "ws-tool" + RUN_ID;
    private static final String EGRESS_NETWORK = "securedev-itest-egress-" + RUN_ID;
    private static final String BACKEND_NETWORK = "securedev-itest-backend-" + RUN_ID;
    private static final String GATEWAY_ROLE = "itest-gateway-" + RUN_ID;
    private static final String NPM_PROXY_ROLE = "itest-npm-" + RUN_ID;

    private static Path testRoot;
    private static WorkspaceContainerRuntime workspaceContainerRuntime;
    private static DockerClient dockerClient;
    private static String workspaceContainerId;

    static boolean dockerImagesAndToolchainsAvailable() {
        Path architectureStore = TOOLCHAIN_STORE_ROOT.resolve(ARCHITECTURE_FOLDER);
        if (!Files.isRegularFile(architectureStore.resolve("node/22.24.0/bin/node"))
                || !Files.isRegularFile(architectureStore.resolve("pnpm/9.15.9/pnpm"))
                || !Files.isRegularFile(architectureStore.resolve("rust/1.100.1/bin/cargo"))) {
            return false;
        }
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
    static void gatewayAndAWorkspaceWithRealToolchains() throws IOException {
        testRoot = Files.createTempDirectory("securedev-itest-toolchains-" + RUN_ID).toRealPath();
        WorkspaceRuntimeProperties workspaceRuntimeProperties = new WorkspaceRuntimeProperties(
                DockerTestSupport.dockerHost(), "securedev-base:1", "securedev-base-tauri:1", 2.0, 2_147_483_648L,
                256, Duration.ofMinutes(30), 3, testRoot.resolve("workspaces").toString(),
                testRoot.resolve("caches").toString(), TOOLCHAIN_STORE_ROOT.toString(), List.of());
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
        String gatewayContainerId = workspaceContainerRuntime.startInfrastructureContainer(
                workspaceContainerSpecFactory.createInfrastructureContainerSpec(new InfrastructureContainerRequest(
                        GATEWAY_ROLE, "securedev-package-gateway:1", "101", List.of(), storageRoot, gatewayStorage,
                        "/var/cache/securedev-gateway", BACKEND_NETWORK, List.of(), 1.0, 268_435_456L, 256,
                        Map.of("net.ipv4.ip_unprivileged_port_start", "0"))));
        workspaceContainerRuntime.connectContainerToNetwork(gatewayContainerId, EGRESS_NETWORK, List.of());

        String workspaceNetwork = PackageNetworkNames.workspaceNetworkOf(WORKSPACE_ID);
        workspaceContainerRuntime.createNetwork(workspaceNetwork, true, itestLabels);
        workspaceContainerRuntime.connectContainerToNetwork(gatewayContainerId, workspaceNetwork,
                List.of(PackageNetworkNames.GATEWAY_ALIAS));
        Path workspaceDirectory = Files.createDirectories(testRoot.resolve("workspaces").resolve(WORKSPACE_ID));
        WorkspaceContainerSpec hardenedSpec = workspaceContainerSpecFactory.createWorkspaceContainerSpec(
                new WorkspaceContainerRequest(1L, WORKSPACE_ID, workspaceDirectory, WorkspaceContainerImage.BASE,
                        TOOLCHAIN_STORE_ROOT.resolve(ARCHITECTURE_FOLDER), TOOLCHAIN_BIN_DIRECTORIES, workspaceNetwork));
        workspaceContainerId = workspaceContainerRuntime.createContainer(withoutWorkspaceLabel(hardenedSpec));
        new WorkspaceCacheStoreImpl(TestCompanies.runtimeFolders(workspaceRuntimeProperties)).writeCargoPackageSource(WORKSPACE_ID);
        workspaceContainerRuntime.startContainer(workspaceContainerId);
        awaitHealthy(npmProxyContainerId);
        awaitHealthy(gatewayContainerId);
    }

    /** The factory's hardened spec minus the workspace label (a running SecureDev app would reap it as an orphan). */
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
        if (workspaceContainerId != null) {
            workspaceContainerRuntime.removeContainer(workspaceContainerId);
        }
        for (String role : List.of(GATEWAY_ROLE, NPM_PROXY_ROLE)) {
            for (WorkspaceContainerSummary serviceContainer : workspaceContainerRuntime.findInfrastructureContainers(role)) {
                workspaceContainerRuntime.removeContainer(serviceContainer.containerId());
            }
        }
        for (String networkName : List.of(EGRESS_NETWORK, BACKEND_NETWORK, PackageNetworkNames.workspaceNetworkOf(WORKSPACE_ID))) {
            workspaceContainerRuntime.removeNetwork(networkName);
        }
        dockerClient.close();
        FileSystemUtils.deleteRecursively(testRoot);
    }

    @Test
    void anInstallFromANonRegistryUrlFailsWithinSecondsWithAClearError() {
        String output = exec("""
                mkdir -p ~/.cache/t-url && cd ~/.cache/t-url && npm init -y >/dev/null
                start=$(date +%s)
                npm install https://codeload.github.com/jonschlinkert/is-number/tar.gz/refs/tags/7.0.0 > out.txt 2>&1
                echo "NPM_EXIT $? SECONDS $(( $(date +%s) - start ))"
                grep -m1 -E 'code (ENOTFOUND|EAI_AGAIN|ECONNREFUSED|ENETUNREACH)' out.txt | sed 's/^/NPM_ERROR /'
                start=$(date +%s)
                pnpm add https://codeload.github.com/jonschlinkert/is-number/tar.gz/refs/tags/7.0.0 > pout.txt 2>&1
                echo "PNPM_EXIT $? SECONDS $(( $(date +%s) - start ))"
                grep -m1 -oE '(ENOTFOUND|EAI_AGAIN|ECONNREFUSED|ENETUNREACH)' pout.txt | sed 's/^/PNPM_ERROR /'
                """);

        assertFalse(output.contains("NPM_EXIT 0"), output);
        assertTrue(secondsOf(output, "NPM_EXIT") <= 15, "npm fails fast: " + output);
        assertTrue(output.contains("NPM_ERROR"), "a clear network error code: " + output);
        assertFalse(output.contains("PNPM_EXIT 0"), output);
        assertTrue(secondsOf(output, "PNPM_EXIT") <= 15, "pnpm fails fast: " + output);
        assertTrue(output.contains("PNPM_ERROR"), output);
    }

    @Test
    void npmInstallsFromTheGateway() {
        String output = exec("""
                mkdir -p ~/.cache/t-npm && cd ~/.cache/t-npm && npm init -y >/dev/null
                npm install is-number@7.0.0 > out.txt 2>&1; echo "NPM_EXIT $?"
                node -e 'console.log("LOADS", require("is-number")(3))'
                grep -c '"resolved": "http://packages/npm/is-number/-/is-number-7.0.0.tgz"' package-lock.json | sed 's/^/LOCK /'
                """);
        assertTrue(output.contains("NPM_EXIT 0"), output);
        assertTrue(output.contains("LOADS true"), output);
        assertTrue(output.contains("LOCK 1"), output);
    }

    @Test
    void cargoFetchesAndBuildsACrateThroughTheCratesCache() {
        String output = exec("""
                cd ~/.cache && rm -rf t-cargo && cargo new --vcs none --quiet t-cargo && cd t-cargo
                printf 'itoa = "=1.0.11"\\n' >> Cargo.toml
                cargo fetch > fetch.txt 2>&1; echo "FETCH_EXIT $?"; tail -3 fetch.txt
                cat > src/main.rs <<'RS'
                fn main() { let mut buffer = itoa::Buffer::new(); println!("BUILT {}", buffer.format(42)); }
                RS
                cargo run --quiet > run.txt 2>&1; echo "RUN_EXIT $?"; tail -3 run.txt
                """);
        assertTrue(output.contains("FETCH_EXIT 0"), output);
        assertTrue(output.contains("RUN_EXIT 0"), output);
        assertTrue(output.contains("BUILT 42"), output);
    }

    private static int secondsOf(String output, String label) {
        return output.lines()
                .filter(line -> line.startsWith(label + " "))
                .map(line -> line.replaceAll(".*SECONDS (\\d+).*", "$1"))
                .mapToInt(Integer::parseInt)
                .findFirst()
                .orElse(Integer.MAX_VALUE);
    }

    /** bash -l as the workspace user, like the browser terminal. */
    private static String exec(String bashScript) {
        String execId = dockerClient.execCreateCmd(workspaceContainerId).withUser("1000:1000")
                .withWorkingDir("/workspace").withAttachStdout(true).withAttachStderr(true)
                .withCmd("bash", "-lc", bashScript).exec().getId();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            dockerClient.execStartCmd(execId).exec(new ResultCallback.Adapter<Frame>() {
                @Override
                public void onNext(Frame frame) {
                    synchronized (output) {
                        output.writeBytes(frame.getPayload());
                    }
                }
            }).awaitCompletion(300, TimeUnit.SECONDS);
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
