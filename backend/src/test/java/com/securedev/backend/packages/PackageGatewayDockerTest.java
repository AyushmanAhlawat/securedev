package com.securedev.backend.packages;

import com.securedev.backend.company.TestCompanies;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.core.command.WaitContainerResultCallback;
import com.securedev.backend.runtime.ContainerHealth;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.DockerWorkspaceContainerRuntime;
import com.securedev.backend.runtime.InfrastructureContainerRequest;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactory;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceContainerSummary;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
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
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Feature I2 (P.5) against REAL Docker and the real images: the gateway allows downloads only (405 for writes),
 * Verdaccio refuses publish/sign-up even when called directly, the rate limit answers 429, the access log has no
 * headers, and a cached npm package is still served with the internet (egress) disconnected.
 * Runs only when Docker and the package images are present. Uses its own "itest" names: never the live proxies.
 * Tagged "network": needs npm and crates.io through the package gateway, so it may fail when the internet is
 * slow; the gate runs and reports it apart.
 */
@Tag("network")
@EnabledIf("com.securedev.backend.packages.PackageGatewayDockerTest#dockerWithPackageImagesAvailable")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PackageGatewayDockerTest {

    private static final String GATEWAY_IMAGE = "securedev-package-gateway:1";
    private static final String NPM_PROXY_IMAGE = "securedev-npm-proxy:1";
    private static final String CLIENT_IMAGE = "securedev-installer:1"; // has curl
    private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 6);
    private static final String EGRESS_NETWORK = "securedev-itest-egress-" + RUN_ID;
    private static final String BACKEND_NETWORK = "securedev-itest-backend-" + RUN_ID;
    private static final String WORKSPACE_NETWORK = "securedev-itest-ws-" + RUN_ID;
    private static final String GATEWAY_ROLE = "itest-gateway-" + RUN_ID;
    private static final String NPM_PROXY_ROLE = "itest-npm-" + RUN_ID;
    private static final String SECRET_HEADER_VALUE = "itest-secret-" + RUN_ID;

    private static Path testRoot;
    private static Path storageRoot;
    private static WorkspaceContainerRuntime workspaceContainerRuntime;
    private static DockerClient dockerClient;
    private static String gatewayContainerId;
    private static String npmProxyContainerId;

    static boolean dockerWithPackageImagesAvailable() {
        try (DockerClient availabilityClient = DockerTestSupport.createDockerClient()) {
            for (String imageName : List.of(GATEWAY_IMAGE, NPM_PROXY_IMAGE, CLIENT_IMAGE)) {
                availabilityClient.inspectImageCmd(imageName).exec();
            }
            return true;
        } catch (Exception dockerOrImageUnavailable) {
            return false;
        }
    }

    @BeforeAll
    static void startGatewayAndNpmCache() throws IOException {
        // A system temp folder, not target/: Docker Desktop's file sharing can keep a stale view of a target/
        // that "mvn clean" just deleted and re-created ("bind source path does not exist").
        testRoot = Files.createTempDirectory("securedev-itest-packages-" + RUN_ID).toRealPath();
        storageRoot = Files.createDirectories(testRoot.resolve("package-store"));
        WorkspaceRuntimeProperties workspaceRuntimeProperties = new WorkspaceRuntimeProperties(
                DockerTestSupport.dockerHost(), "securedev-base:1", "securedev-base-tauri:1", 1.0, 2_147_483_648L,
                256, Duration.ofMinutes(30), 3, testRoot.resolve("workspaces").toString(),
                testRoot.resolve("workspace-caches").toString(), testRoot.resolve("toolchain-store").toString(),
                List.of());
        workspaceContainerRuntime = new DockerWorkspaceContainerRuntime(workspaceRuntimeProperties,
                DockerTestSupport.testRuntimeInstance());
        WorkspaceContainerSpecFactory workspaceContainerSpecFactory =
                new WorkspaceContainerSpecFactoryImpl(workspaceRuntimeProperties, TestCompanies.runtimeFolders(workspaceRuntimeProperties));
        dockerClient = DockerTestSupport.createDockerClient();

        workspaceContainerRuntime.createNetwork(EGRESS_NETWORK, false, Map.of(WorkspaceContainerLabels.ROLE, "itest"));
        workspaceContainerRuntime.createNetwork(BACKEND_NETWORK, true, Map.of(WorkspaceContainerLabels.ROLE, "itest"));
        workspaceContainerRuntime.createNetwork(WORKSPACE_NETWORK, true, Map.of(WorkspaceContainerLabels.ROLE, "itest"));

        Path npmStorage = Files.createDirectories(storageRoot.resolve("npm"));
        npmProxyContainerId = workspaceContainerRuntime.startInfrastructureContainer(
                workspaceContainerSpecFactory.createInfrastructureContainerSpec(new InfrastructureContainerRequest(
                        NPM_PROXY_ROLE, NPM_PROXY_IMAGE, "10001", List.of(), storageRoot, npmStorage,
                        "/verdaccio/storage", BACKEND_NETWORK, List.of("verdaccio"), 1.0, 1_073_741_824L, 256, Map.of())));
        workspaceContainerRuntime.connectContainerToNetwork(npmProxyContainerId, EGRESS_NETWORK, List.of());

        Path gatewayStorage = Files.createDirectories(storageRoot.resolve("gateway"));
        Files.createDirectories(gatewayStorage.resolve("logs"));
        Files.createDirectories(gatewayStorage.resolve("crates"));
        Files.createDirectories(gatewayStorage.resolve("maven"));
        gatewayContainerId = workspaceContainerRuntime.startInfrastructureContainer(
                workspaceContainerSpecFactory.createInfrastructureContainerSpec(new InfrastructureContainerRequest(
                        GATEWAY_ROLE, GATEWAY_IMAGE, "101",
                        // The production limits: the parallel-install test must pass with exactly these.
                        List.of("GATEWAY_REQUESTS_PER_SECOND=50", "GATEWAY_REQUEST_BURST=300",
                                "GATEWAY_CONNECTIONS_PER_SOURCE=128", "GATEWAY_CRATES_CACHE_MAX_SIZE=1g"),
                        storageRoot, gatewayStorage, "/var/cache/securedev-gateway", BACKEND_NETWORK, List.of(),
                        0.5, 268_435_456L, 128, Map.of("net.ipv4.ip_unprivileged_port_start", "0"))));
        workspaceContainerRuntime.connectContainerToNetwork(gatewayContainerId, EGRESS_NETWORK, List.of());
        workspaceContainerRuntime.connectContainerToNetwork(gatewayContainerId, WORKSPACE_NETWORK, List.of("packages"));

        awaitHealthy(npmProxyContainerId);
        awaitHealthy(gatewayContainerId);
    }

    @AfterAll
    static void removeEverything() throws IOException {
        if (workspaceContainerRuntime == null) {
            return;
        }
        for (String role : List.of(GATEWAY_ROLE, NPM_PROXY_ROLE)) {
            for (WorkspaceContainerSummary serviceContainer : workspaceContainerRuntime.findInfrastructureContainers(role)) {
                workspaceContainerRuntime.removeContainer(serviceContainer.containerId());
            }
        }
        for (String networkName : List.of(EGRESS_NETWORK, BACKEND_NETWORK, WORKSPACE_NETWORK)) {
            workspaceContainerRuntime.removeNetwork(networkName);
        }
        dockerClient.close();
        FileSystemUtils.deleteRecursively(testRoot);
    }

    @Test
    @Order(1)
    void writesAre405AndUnknownRoutesAre404() {
        String output = runClient(WORKSPACE_NETWORK, """
                for method in PUT POST DELETE PATCH; do
                  printf '%s %s\\n' "$method" "$(curl -s -o /dev/null -w '%{http_code}' -X "$method" \\
                      -H 'Authorization: Bearer SECRET' -H 'Content-Type: application/json' --data '{}' \\
                      http://packages/npm/is-number)"
                done
                printf 'LOGIN %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' -X PUT --data '{}' \\
                    http://packages/npm/-/user/org.couchdb.user:someone)"
                printf 'GITHUB %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' http://packages/github/x/y)"
                printf 'HEALTH %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' http://packages/healthz)"
                """.replace("SECRET", SECRET_HEADER_VALUE));

        for (String method : List.of("PUT", "POST", "DELETE", "PATCH", "LOGIN")) {
            assertTrue(output.contains(method + " 405"), output);
        }
        assertTrue(output.contains("GITHUB 404"), output);
        assertTrue(output.contains("HEALTH 200"), output);
    }

    /** T-G1: Maven Central through the gateway — downloads only, no dot segments, the original path logged. */
    @Test
    @Order(2)
    void mavenCentralIsDownloadOnly() throws IOException {
        String pom = "/maven2/org/junit/jupiter/junit-jupiter-api/5.11.4/junit-jupiter-api-5.11.4.pom";
        String output = runClient(WORKSPACE_NETWORK, """
                printf 'POM %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' http://packages@ARTIFACT@)"
                printf 'PUTPOM %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' -X PUT --data x http://packages@ARTIFACT@)"
                printf 'DOTS %s\\n' "$(curl -s --path-as-is -o /dev/null -w '%{http_code}' http://packages/maven2/org/../../etc/passwd)"
                printf 'HIDDEN %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' http://packages/maven2/.m2/settings.xml)"
                """.replace("@ARTIFACT@", pom));
        assertTrue(output.contains("POM 200"), output);
        assertTrue(output.contains("PUTPOM 405"), output);
        assertTrue(output.contains("DOTS 404") || output.contains("DOTS 400"), output);
        assertTrue(output.contains("HIDDEN 404"), output);
        assertTrue(Files.readString(storageRoot.resolve("gateway/logs/access.log")).contains("\"path\":\"" + pom + "\""));
    }

    @Test
    @Order(3)
    void publishUnpublishAndSignUpAreRefusedEvenDirectlyByVerdaccio() {
        String output = runClient(BACKEND_NETWORK, """
                printf 'PUBLISH %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' -X PUT -H 'Content-Type: application/json' \\
                    --data '{"name":"securedev-itest-pkg","versions":{},"_attachments":{}}' \\
                    http://verdaccio:4873/securedev-itest-pkg)"
                printf 'SIGNUP %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' -X PUT -H 'Content-Type: application/json' \\
                    --data '{"name":"itest","password":"itest-password"}' \\
                    http://verdaccio:4873/-/user/org.couchdb.user:itest)"
                printf 'UNPUBLISH %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' -X DELETE \\
                    http://verdaccio:4873/is-number/-rev/1)"
                printf 'WEB %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' http://verdaccio:4873/)"
                """);

        for (String writeAttempt : List.of("PUBLISH", "SIGNUP", "UNPUBLISH")) {
            String statusCode = statusOf(output, writeAttempt);
            assertTrue(statusCode.startsWith("4"), writeAttempt + " must be refused: " + output);
        }
        assertFalse(statusOf(output, "WEB").startsWith("2"), "no web UI: " + output);
    }

    @Test
    @Order(4)
    void aCachedPackageIsServedWithTheInternetDisconnected() {
        String fetchScript = """
                printf 'META %s\\n' "$(curl -s -o /tmp/meta.json -w '%{http_code}' http://packages/npm/is-number)"
                grep -o 'http://packages/npm/is-number/-/is-number-7.0.0.tgz' /tmp/meta.json | head -1
                printf 'TGZ %s\\n' "$(curl -s -o /tmp/p.tgz -w '%{http_code}' http://packages/npm/is-number/-/is-number-7.0.0.tgz)"
                printf 'SCOPED %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' http://packages/npm/@types%2fnode)"
                printf 'SCOPED_SLASH %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' http://packages/npm/@types/node)"
                """;
        String onlineOutput = runClient(WORKSPACE_NETWORK, fetchScript);
        assertEquals("200", statusOf(onlineOutput, "META"), onlineOutput);
        assertTrue(onlineOutput.contains("http://packages/npm/is-number/-/is-number-7.0.0.tgz"),
                "tarball URLs point at the gateway: " + onlineOutput);
        assertEquals("200", statusOf(onlineOutput, "TGZ"), onlineOutput);
        assertEquals("200", statusOf(onlineOutput, "SCOPED"), "npm's scoped form passes through: " + onlineOutput);
        assertEquals("200", statusOf(onlineOutput, "SCOPED_SLASH"), onlineOutput);

        workspaceContainerRuntime.disconnectContainerFromNetwork(npmProxyContainerId, EGRESS_NETWORK);
        workspaceContainerRuntime.disconnectContainerFromNetwork(gatewayContainerId, EGRESS_NETWORK);
        try {
            String offlineOutput = runClient(WORKSPACE_NETWORK, fetchScript);
            assertEquals("200", statusOf(offlineOutput, "META"), offlineOutput);
            assertEquals("200", statusOf(offlineOutput, "TGZ"), offlineOutput);
        } finally {
            workspaceContainerRuntime.connectContainerToNetwork(npmProxyContainerId, EGRESS_NETWORK, List.of());
            workspaceContainerRuntime.connectContainerToNetwork(gatewayContainerId, EGRESS_NETWORK, List.of());
        }
    }

    @Test
    @Order(5)
    void aBurstOf200ParallelGetsLikeAnInstallIsNeverLimited() {
        String output = runClient(WORKSPACE_NETWORK, """
                seq 1 200 | xargs -P 100 -I{} curl -s -o /dev/null -w '%{http_code}\\n' \\
                    'http://packages/npm/is-number?n={}' | sort | uniq -c
                """);
        assertTrue(output.matches("(?s)\\s*200 200\\s*"), "all 200 requests answered 200: " + output);
    }

    @Test
    @Order(6)
    void farMoreRequestsThanAnyInstallFromOneSourceGet429() throws InterruptedException {
        Thread.sleep(7_000); // the bucket refills after the previous test (50/s, burst 300)
        String output = runClient(WORKSPACE_NETWORK, """
                seq 1 2000 | xargs -P 100 -I{} curl -s -o /dev/null -w '%{http_code}\\n' \\
                    'http://packages/npm/is-number?n={}' | sort | uniq -c
                """);
        assertTrue(output.contains(" 429"), output);
        assertTrue(output.contains(" 200"), "the first ones still pass: " + output);
    }

    @Test
    @Order(7)
    void theAccessLogHasMethodPathStatusAndSourceButNeverHeaders() throws IOException {
        String accessLog = Files.readString(storageRoot.resolve("gateway/logs/access.log"));

        assertTrue(accessLog.contains("\"method\":\"PUT\""), accessLog);
        assertTrue(accessLog.contains("\"path\":\"/npm/is-number\""), accessLog);
        assertTrue(accessLog.contains("\"status\":405"), accessLog);
        assertTrue(accessLog.contains("\"source\":\""), accessLog);
        assertFalse(accessLog.contains(SECRET_HEADER_VALUE), "no header values in the log");
        assertFalse(accessLog.toLowerCase().contains("authorization"), "no header names in the log");
        assertFalse(accessLog.toLowerCase().contains("user-agent") || accessLog.contains("curl/"), "no user agent");
    }

    // ---------- helpers ----------

    /** A throwaway curl container on one network (stdout only), labelled so SecureDev's cleanup can see it. */
    private static String runClient(String networkName, String shellScript) {
        String clientId = dockerClient.createContainerCmd(CLIENT_IMAGE)
                .withName("securedev-itest-client-" + UUID.randomUUID().toString().substring(0, 8))
                .withUser("1000:1000")
                .withEntrypoint("sh", "-c")
                .withCmd(shellScript)
                .withLabels(Map.of(WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                        WorkspaceContainerLabels.KIND, "itest-client"))
                .withHostConfig(HostConfig.newHostConfig().withNetworkMode(networkName))
                .exec().getId();
        try {
            dockerClient.startContainerCmd(clientId).exec();
            dockerClient.waitContainerCmd(clientId).exec(new WaitContainerResultCallback())
                    .awaitStatusCode(180, TimeUnit.SECONDS);
            ByteArrayOutputStream standardOutput = new ByteArrayOutputStream();
            dockerClient.logContainerCmd(clientId).withStdOut(true).withStdErr(false).withTailAll()
                    .exec(new com.github.dockerjava.api.async.ResultCallback.Adapter<Frame>() {
                        @Override
                        public void onNext(Frame frame) {
                            synchronized (standardOutput) {
                                standardOutput.writeBytes(frame.getPayload());
                            }
                        }
                    }).awaitCompletion(30, TimeUnit.SECONDS);
            synchronized (standardOutput) {
                return standardOutput.toString(StandardCharsets.UTF_8);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        } finally {
            dockerClient.removeContainerCmd(clientId).withForce(true).exec();
        }
    }

    private static String statusOf(String output, String label) {
        return output.lines()
                .filter(line -> line.startsWith(label + " "))
                .map(line -> line.substring(label.length() + 1).trim())
                .findFirst()
                .orElse("missing");
    }

    private static void awaitHealthy(String containerId) {
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        ContainerHealth containerHealth = workspaceContainerRuntime.containerHealth(containerId);
        while (containerHealth != ContainerHealth.HEALTHY && System.nanoTime() < deadlineNanos) {
            try {
                Thread.sleep(500);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            containerHealth = workspaceContainerRuntime.containerHealth(containerId);
        }
        assertEquals(ContainerHealth.HEALTHY, containerHealth, "service container did not become healthy");
    }
}
