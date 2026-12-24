package com.securedev.backend.preview;

import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.packages.PackageNetworkNames;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.runtime.InfrastructureContainerSpec;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.runtime.WorkspaceContainerSpec;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactory;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Feature I4 decision 5 with in-memory Docker: the gateway is started on first use (loopback-published, read-only
 * config, locked down), allows EXACTLY the open previews' container address + port, joins and leaves workspace
 * networks, and every change is confirmed by its generation. A local stand-in answers the generation endpoint.
 */
class PreviewGatewayImplTest {

    private static final Pattern GENERATION = Pattern.compile("default \"(\\d+)\"");

    @TempDir
    Path temporaryDirectory;

    private final FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime = new FakeWorkspaceContainerRuntime();
    private HttpServer standIn;
    private Path storageRoot;
    private PreviewGatewayImpl previewGateway;

    @BeforeEach
    void gatewayWithAStandIn() throws IOException {
        Path realTemporaryDirectory = temporaryDirectory.toRealPath();
        storageRoot = realTemporaryDirectory.resolve("preview-gateway");
        Path workspaceRoot = Files.createDirectories(realTemporaryDirectory.resolve("workspaces"));
        WorkspaceRuntimeProperties workspaceRuntimeProperties = new WorkspaceRuntimeProperties(
                "unix:///var/run/docker.sock", "securedev-base:1", "securedev-base-tauri:1",
                1.0, 2_147_483_648L, 256, Duration.ofMinutes(30), 3, workspaceRoot.toString(),
                realTemporaryDirectory.resolve("caches").toString(),
                realTemporaryDirectory.resolve("toolchains").toString(), List.of());
        WorkspaceContainerSpecFactory workspaceContainerSpecFactory = new WorkspaceContainerSpecFactoryImpl(
                workspaceRuntimeProperties, TestCompanies.runtimeFolders(workspaceRuntimeProperties));
        PreviewProperties defaults = TestPreviewProperties.defaults();
        PreviewProperties enabled = new PreviewProperties(defaults.listenerPort(), defaults.listenerAddress(),
                defaults.hostSuffix(), defaults.publicScheme(), defaults.publicPort(), defaults.secureCookie(),
                defaults.ticketTimeToLive(), defaults.cookieMaxAge(), defaults.maxPreviewsPerWorkspace(),
                defaults.maxRequestBodyBytes(), defaults.upstreamTimeout(), defaults.websocketIdleTimeout(),
                defaults.requestsPerSecond(), defaults.requestBurst(), defaults.highVolumeBytes(),
                defaults.highVolumeWindow(), true, "securedev-preview-gateway:1", "preview-gateway",
                "securedev-preview-edge", storageRoot.toString(), 1.0, 268_435_456L, 256);
        previewGateway = new PreviewGatewayImpl(enabled, fakeWorkspaceContainerRuntime, workspaceContainerSpecFactory);

        // Stands in for nginx: answers the generation of the config file, only with the key in that file.
        standIn = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        standIn.createContext(PreviewGatewayImpl.GENERATION_PATH, exchange -> {
            String config = Files.readString(storageRoot.resolve("config/preview.conf"));
            String key = exchange.getRequestHeaders().getFirst(PreviewGatewayImpl.KEY_HEADER);
            boolean keyOk = key != null && config.contains("\"" + key + "\" 1;");
            Matcher generation = GENERATION.matcher(config);
            byte[] body = (keyOk && generation.find() ? generation.group(1) : "refused").getBytes(StandardCharsets.US_ASCII);
            exchange.sendResponseHeaders(keyOk ? 200 : 403, body.length);
            try (OutputStream responseBody = exchange.getResponseBody()) {
                responseBody.write(body);
            }
        });
        standIn.start();
        fakeWorkspaceContainerRuntime.publishLoopbackPortsAt(standIn.getAddress().getPort());
    }

    @AfterEach
    void stopStandIn() {
        standIn.stop(0);
    }

    @Test
    void theGatewayAllowsExactlyTheOpenPreviewsTargetsAndFollowsTheirNetworks() throws IOException {
        String containerA = workspaceContainerOnItsNetwork("ws-gwa00001");
        String containerB = workspaceContainerOnItsNetwork("ws-gwb00001");
        assertTrue(previewGateway.endpoint().isEmpty(), "started on first use only");

        PreviewTarget targetA = previewGateway.openTarget("aaaaaaaaaaaaaaaaaaaa", "ws-gwa00001", containerA, 5173);
        String gatewayId = fakeWorkspaceContainerRuntime.findInfrastructureContainers("preview-gateway").getFirst().containerId();
        InfrastructureContainerSpec gatewaySpec = fakeWorkspaceContainerRuntime.infrastructureSpecOf(gatewayId).orElseThrow();
        assertEquals("101", gatewaySpec.containerUser());
        assertEquals(List.of(8080), gatewaySpec.loopbackPublishedPorts());
        assertEquals("securedev-preview-edge", gatewaySpec.networkName());
        assertTrue(gatewaySpec.mounts().getFirst().readOnly(), "its config is read-only for it");
        assertEquals(List.of("ALL"), gatewaySpec.droppedCapabilities());

        assertEquals(fakeWorkspaceContainerRuntime.containerAddressOn(containerA,
                PackageNetworkNames.workspaceNetworkOf("ws-gwa00001")).orElseThrow() + ":5173", targetA.hostAndPort(),
                "exactly A's address on A's own network");
        assertTrue(fakeWorkspaceContainerRuntime.isConnected(gatewayId, PackageNetworkNames.workspaceNetworkOf("ws-gwa00001")));
        assertFalse(fakeWorkspaceContainerRuntime.isConnected(gatewayId, PackageNetworkNames.workspaceNetworkOf("ws-gwb00001")),
                "never on a network without a preview");
        String config = config();
        assertTrue(config.contains("\"" + targetA.hostAndPort() + "\" 1;"));
        assertEquals(1, count(config, "\" 1;\n") - 1, "one target (+ the key line)");
        assertTrue(config.contains("172.30.") && config.contains("/24 1;"), "the edge subnet only");
        // Never "other"; the group class is the ACL mask through which the gateway (uid 101) reads it under rootless (J1).
        assertEquals("rw-r-----", PosixFilePermissions.toString(Files.getPosixFilePermissions(storageRoot.resolve("config/preview.conf"))));
        assertEquals("rwxr-x---", PosixFilePermissions.toString(Files.getPosixFilePermissions(storageRoot.resolve("config"))));

        PreviewTarget targetB = previewGateway.openTarget("bbbbbbbbbbbbbbbbbbbb", "ws-gwb00001", containerB, 3000);
        PreviewTarget secondOnA = previewGateway.openTarget("cccccccccccccccccccc", "ws-gwa00001", containerA, 5000);
        assertTrue(config().contains("\"" + targetB.hostAndPort() + "\" 1;"));
        assertTrue(config().contains("\"" + secondOnA.hostAndPort() + "\" 1;"));
        assertEquals(3, fakeWorkspaceContainerRuntime.reloadedContainerIds().size(), "each change applied with SIGHUP");

        previewGateway.closeTarget("aaaaaaaaaaaaaaaaaaaa");
        assertFalse(config().contains("\"" + targetA.hostAndPort() + "\" 1;"), "a closed preview's target is gone");
        assertTrue(fakeWorkspaceContainerRuntime.isConnected(gatewayId, PackageNetworkNames.workspaceNetworkOf("ws-gwa00001")),
                "A still has a preview on 5000");
        previewGateway.closeTarget("cccccccccccccccccccc");
        assertFalse(fakeWorkspaceContainerRuntime.isConnected(gatewayId, PackageNetworkNames.workspaceNetworkOf("ws-gwa00001")),
                "the last preview of A closed: the gateway left A's network");
        assertTrue(fakeWorkspaceContainerRuntime.isConnected(gatewayId, PackageNetworkNames.workspaceNetworkOf("ws-gwb00001")));
        assertEquals(List.of(targetB), previewGateway.allowedTargets());
    }

    @Test
    void aContainerWithoutItsWorkspaceNetworkIsRefusedAndAddsNoTarget() {
        String containerWithoutNetwork = fakeWorkspaceContainerRuntime.createContainer(spec("ws-gwn00001"));
        fakeWorkspaceContainerRuntime.startContainer(containerWithoutNetwork);
        fakeWorkspaceContainerRuntime.createNetwork(PackageNetworkNames.workspaceNetworkOf("ws-gwn00001"), true, Map.of());

        PreviewGatewayUnavailableException refused = assertThrows(PreviewGatewayUnavailableException.class,
                () -> previewGateway.openTarget("dddddddddddddddddddd", "ws-gwn00001", containerWithoutNetwork, 5173));
        assertTrue(refused.noWorkspaceNetwork());
        assertTrue(previewGateway.allowedTargets().isEmpty());
    }

    @Test
    void aRestartGetsANewKeyAndRejoinsTheNetworksOfOpenPreviews() throws IOException {
        String containerA = workspaceContainerOnItsNetwork("ws-gwr00001");
        previewGateway.openTarget("eeeeeeeeeeeeeeeeeeee", "ws-gwr00001", containerA, 5173);
        String firstKey = previewGateway.endpoint().orElseThrow().key();
        String oldGatewayId = fakeWorkspaceContainerRuntime.findInfrastructureContainers("preview-gateway").getFirst().containerId();

        fakeWorkspaceContainerRuntime.removeContainer(oldGatewayId); // e.g. "docker rm" by an admin
        previewGateway.restartIfGone();

        String newGatewayId = fakeWorkspaceContainerRuntime.findInfrastructureContainers("preview-gateway").getFirst().containerId();
        assertFalse(newGatewayId.equals(oldGatewayId));
        assertFalse(previewGateway.endpoint().orElseThrow().key().equals(firstKey), "a fresh key");
        assertFalse(config().contains(firstKey), "the old key works nowhere");
        assertTrue(fakeWorkspaceContainerRuntime.isConnected(newGatewayId, PackageNetworkNames.workspaceNetworkOf("ws-gwr00001")));
    }

    @Test
    void whenDisabledNothingIsStartedAndNothingCanBeForwarded() {
        PreviewProperties disabled = TestPreviewProperties.defaults();
        PreviewGatewayImpl disabledGateway = new PreviewGatewayImpl(disabled, fakeWorkspaceContainerRuntime,
                new WorkspaceContainerSpecFactoryImpl(new WorkspaceRuntimeProperties("unix:///var/run/docker.sock",
                        "securedev-base:1", "securedev-base-tauri:1", 1.0, 1L, 1, Duration.ofMinutes(1), 1,
                        temporaryDirectory.toString(), temporaryDirectory.toString(), temporaryDirectory.toString(), List.of()),
                        TestCompanies.mappedFolders(java.util.Map.of())));
        PreviewTarget target = disabledGateway.openTarget("ffffffffffffffffffff", "ws-x", "container", 5173);
        assertNull(target.address());
        assertTrue(disabledGateway.endpoint().isEmpty());
        assertTrue(fakeWorkspaceContainerRuntime.findInfrastructureContainers("preview-gateway").isEmpty());
        assertThrows(WorkspaceContainerRuntimeException.class, () -> fakeWorkspaceContainerRuntime.reloadInfrastructureContainer("nope"));
    }

    // ---------- helpers ----------

    private String workspaceContainerOnItsNetwork(String workspaceId) {
        String networkName = PackageNetworkNames.workspaceNetworkOf(workspaceId);
        fakeWorkspaceContainerRuntime.createNetwork(networkName, true, Map.of());
        String containerId = fakeWorkspaceContainerRuntime.createContainer(spec(workspaceId));
        fakeWorkspaceContainerRuntime.startContainer(containerId);
        fakeWorkspaceContainerRuntime.connectContainerToNetwork(containerId, networkName, List.of());
        return containerId;
    }

    private static WorkspaceContainerSpec spec(String workspaceId) {
        return new WorkspaceContainerSpec("securedev-" + workspaceId, "securedev-base:1", workspaceId, "1000:1000",
                "/workspace", List.of("sleep", "infinity"), List.of(),
                Map.of("managed-by", "securedev", "securedev.workspace-id", workspaceId), List.of(), Map.of(), "none",
                true, List.of("ALL"), List.of(), 1, 1, 1, 1);
    }

    private String config() throws IOException {
        return Files.readString(storageRoot.resolve("config/preview.conf"));
    }

    private static int count(String text, String part) {
        int count = 0;
        for (int index = text.indexOf(part); index >= 0; index = text.indexOf(part, index + 1)) {
            count++;
        }
        return count;
    }
}
