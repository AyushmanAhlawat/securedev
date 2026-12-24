package com.securedev.backend.preview;

import com.securedev.backend.packages.PackageNetworkNames;
import com.securedev.backend.runtime.ContainerHealth;
import com.securedev.backend.runtime.InfrastructureContainerRequest;
import com.securedev.backend.runtime.ManagedNetworkSummary;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactory;
import com.securedev.backend.runtime.WorkspaceContainerSpecRefusedException;
import com.securedev.backend.runtime.WorkspaceContainerSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * Starts the preview gateway on first use and keeps its config (key, edge subnet, allowed targets) in a folder
 * mounted read-only; changes are applied with SIGHUP and confirmed through a generation number.
 */
@Component
public class PreviewGatewayImpl implements PreviewGateway {

    private static final Logger LOGGER = LoggerFactory.getLogger(PreviewGatewayImpl.class);
    /** The image's own non-root user and listening port (docker/preview-gateway). */
    static final String GATEWAY_CONTAINER_USER = "101";
    static final int GATEWAY_CONTAINER_PORT = 8080;
    static final String KEY_HEADER = "X-SecureDev-Preview-Key";
    static final String TARGET_HEADER = "X-SecureDev-Preview-Target";
    static final String GENERATION_PATH = "/__securedev/generation";
    private static final String CONFIG_FOLDER = "config";
    private static final String CONFIG_FILE = "preview.conf";
    private static final String CONFIG_CONTAINER_PATH = "/etc/securedev-preview";
    private static final String EDGE_NETWORK_ROLE = "preview-edge";
    private static final Pattern IPV4 = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");
    private static final Pattern IPV4_SUBNET = Pattern.compile("^\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}/\\d{1,2}$");
    private static final Duration HEALTHY_WAIT = Duration.ofSeconds(30);
    private static final Duration GENERATION_WAIT = Duration.ofSeconds(10);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(100);
    private static final Duration RELOAD_RETRY_EVERY = Duration.ofSeconds(2);

    private final PreviewProperties previewProperties;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final WorkspaceContainerSpecFactory workspaceContainerSpecFactory;
    private final Path storageRootDirectory;
    private final SecureRandom secureRandom = new SecureRandom();
    /** Start, target changes and restarts never overlap. */
    private final ReentrantLock gatewayLock = new ReentrantLock();
    private final Map<String, PreviewTarget> targetsByPreviewId = new LinkedHashMap<>();
    private volatile PreviewGatewayEndpoint runningEndpoint;
    private String gatewayContainerId;
    private List<String> edgeSubnets = List.of();
    private long generation;

    public PreviewGatewayImpl(PreviewProperties previewProperties, WorkspaceContainerRuntime workspaceContainerRuntime,
                              WorkspaceContainerSpecFactory workspaceContainerSpecFactory) {
        this.previewProperties = previewProperties;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.workspaceContainerSpecFactory = workspaceContainerSpecFactory;
        this.storageRootDirectory = Paths.get(previewProperties.gatewayStorageRootDirectory()).toAbsolutePath().normalize();
    }

    /** A gateway left from before a restart has an old key and targets: removed (it is started again on first use). */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (!enabled()) {
            return;
        }
        Thread.ofVirtual().name("preview-gateway-cleanup").start(() -> withLock(() -> {
            try {
                removeGatewayContainers();
                Files.deleteIfExists(configFolder().resolve(CONFIG_FILE));
            } catch (WorkspaceContainerRuntimeException | IOException cleanupFailure) {
                LOGGER.warn("Old preview gateway not removed ({})", cleanupFailure.getClass().getSimpleName());
            }
            return null;
        }));
    }

    @Override
    public boolean enabled() {
        return previewProperties.gatewayEnabled();
    }

    @Override
    public PreviewTarget openTarget(String previewId, String workspaceId, String containerId, int port) {
        if (!enabled()) {
            return new PreviewTarget(previewId, workspaceId, containerId, null, port);
        }
        return withLock(() -> {
            try {
                ensureStarted();
                String workspaceNetwork = PackageNetworkNames.workspaceNetworkOf(workspaceId);
                // The address comes from Docker, for exactly this container on exactly its own workspace network.
                String address = workspaceContainerRuntime.containerAddressOn(containerId, workspaceNetwork)
                        .filter(PreviewGatewayImpl::isIpv4)
                        .orElseThrow(() -> new PreviewGatewayUnavailableException(
                                "The workspace has no network for previews; reopen its terminal", true));
                workspaceContainerRuntime.connectContainerToNetwork(gatewayContainerId, workspaceNetwork, List.of());
                PreviewTarget previewTarget = new PreviewTarget(previewId, workspaceId, containerId, address, port);
                targetsByPreviewId.put(previewId, previewTarget);
                try {
                    applyConfig();
                } catch (RuntimeException | IOException applyFailure) {
                    targetsByPreviewId.remove(previewId);
                    leaveNetworkIfUnused(workspaceId);
                    throw applyFailure;
                }
                return previewTarget;
            } catch (WorkspaceContainerRuntimeException | WorkspaceContainerSpecRefusedException | IOException failure) {
                LOGGER.warn("Preview gateway not ready for {} ({})", workspaceId, safeMessageOf(failure));
                throw new PreviewGatewayUnavailableException("The preview could not be prepared. Try again.", false);
            }
        });
    }

    @Override
    public void closeTarget(String previewId) {
        if (!enabled()) {
            return;
        }
        withLock(() -> {
            PreviewTarget removed = targetsByPreviewId.remove(previewId);
            if (removed == null) {
                return null;
            }
            if (gatewayContainerId == null) {
                return null;
            }
            // Leaving the network first: even if the config cannot be applied, the workspace is out of reach.
            try {
                leaveNetworkIfUnused(removed.workspaceId());
            } catch (RuntimeException leaveFailure) {
                LOGGER.warn("Preview gateway did not leave a workspace network ({})", safeMessageOf(leaveFailure));
            }
            try {
                applyConfig();
            } catch (RuntimeException | IOException applyFailure) {
                // The backend no longer forwards to it either way; the next change rewrites the whole config.
                LOGGER.warn("Preview gateway not updated after a close ({})", safeMessageOf(applyFailure));
            }
            return null;
        });
    }

    @Override
    public Optional<PreviewGatewayEndpoint> endpoint() {
        return Optional.ofNullable(runningEndpoint);
    }

    @Override
    public void restartIfGone() {
        if (!enabled()) {
            return;
        }
        withLock(() -> {
            if (gatewayContainerId == null) {
                return null;
            }
            ContainerHealth containerHealth = workspaceContainerRuntime.containerHealth(gatewayContainerId);
            if (containerHealth == ContainerHealth.HEALTHY || containerHealth == ContainerHealth.STARTING) {
                return null;
            }
            LOGGER.warn("Preview gateway is {}: starting it again", containerHealth);
            gatewayContainerId = null;
            runningEndpoint = null;
            try {
                ensureStarted();
            } catch (RuntimeException | IOException restartFailure) {
                LOGGER.warn("Preview gateway not restarted ({})", restartFailure.getClass().getSimpleName());
            }
            return null;
        });
    }

    // ---------- start and config ----------

    private void ensureStarted() throws IOException {
        if (gatewayContainerId != null
                && workspaceContainerRuntime.containerHealth(gatewayContainerId) != ContainerHealth.MISSING
                && workspaceContainerRuntime.containerHealth(gatewayContainerId) != ContainerHealth.NOT_RUNNING) {
            return;
        }
        workspaceContainerRuntime.createNetwork(previewProperties.gatewayEdgeNetwork(), false,
                Map.of(WorkspaceContainerLabels.ROLE, EDGE_NETWORK_ROLE));
        edgeSubnets = workspaceContainerRuntime.findManagedNetworks().stream()
                .filter(network -> network.networkName().equals(previewProperties.gatewayEdgeNetwork()))
                .map(ManagedNetworkSummary::subnets)
                .findFirst().orElse(List.of())
                .stream().filter(subnet -> IPV4_SUBNET.matcher(subnet).matches()).toList();
        if (edgeSubnets.isEmpty()) {
            throw new WorkspaceContainerRuntimeException("The preview edge network has no IPv4 subnet");
        }
        // A fresh key per start: a key from an old config never works again.
        byte[] keyBytes = new byte[32];
        secureRandom.nextBytes(keyBytes);
        String key = Base64.getUrlEncoder().withoutPadding().encodeToString(keyBytes);
        generation++;
        writeConfig(key);
        removeGatewayContainers();
        Path configFolder = configFolder();
        gatewayContainerId = workspaceContainerRuntime.startInfrastructureContainer(
                workspaceContainerSpecFactory.createInfrastructureContainerSpec(new InfrastructureContainerRequest(
                        previewProperties.gatewayRole(), previewProperties.gatewayImage(), GATEWAY_CONTAINER_USER,
                        List.of(), storageRootDirectory, configFolder, CONFIG_CONTAINER_PATH,
                        previewProperties.gatewayEdgeNetwork(), List.of(), previewProperties.gatewayCpuLimit(),
                        previewProperties.gatewayMemoryBytes(), previewProperties.gatewayPidsLimit(), Map.of(),
                        true, List.of(GATEWAY_CONTAINER_PORT))));
        int hostPort = workspaceContainerRuntime.loopbackPublishedPortOf(gatewayContainerId, GATEWAY_CONTAINER_PORT)
                .orElseThrow(() -> new WorkspaceContainerRuntimeException("The preview gateway has no published port"));
        // After a restart: back on the networks of the workspaces that still have previews.
        for (PreviewTarget previewTarget : targetsByPreviewId.values()) {
            workspaceContainerRuntime.connectContainerToNetwork(gatewayContainerId,
                    PackageNetworkNames.workspaceNetworkOf(previewTarget.workspaceId()), List.of());
        }
        awaitHealthy();
        PreviewGatewayEndpoint startingEndpoint = new PreviewGatewayEndpoint(hostPort, key);
        awaitGeneration(startingEndpoint, false);
        runningEndpoint = startingEndpoint;
        LOGGER.info("Preview gateway started");
    }

    private void applyConfig() throws IOException {
        generation++;
        writeConfig(runningEndpoint.key());
        workspaceContainerRuntime.reloadInfrastructureContainer(gatewayContainerId);
        awaitGeneration(runningEndpoint, true);
    }

    /** Only SecureDev-made values: a base64url key, IPv4 subnets, IPv4:port targets and a number. */
    private void writeConfig(String key) throws IOException {
        StringBuilder config = new StringBuilder("# Written by SecureDev; applied with SIGHUP. Never edit by hand.\n");
        config.append("map $http_x_securedev_preview_key $securedev_key_ok {\n    default 0;\n    \"")
                .append(key).append("\" 1;\n}\n");
        config.append("geo $securedev_from_edge {\n    default 0;\n");
        edgeSubnets.forEach(subnet -> config.append("    ").append(subnet).append(" 1;\n"));
        config.append("}\n");
        config.append("map $http_x_securedev_preview_target $securedev_target_ok {\n    default 0;\n");
        targetsByPreviewId.values().stream().map(PreviewTarget::hostAndPort).distinct().sorted()
                .forEach(target -> config.append("    \"").append(target).append("\" 1;\n"));
        config.append("}\n");
        config.append("map $host $securedev_generation {\n    default \"").append(generation).append("\";\n}\n");

        // Rewritten IN PLACE (same file): a renamed-over file can look missing for a moment through Docker Desktop's
        // file sharing, and nginx would then keep its old config. Only SecureDev reloads it, after the write is done.
        Path configFile = configFolder().resolve(CONFIG_FILE);
        try (FileChannel fileChannel = FileChannel.open(configFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer bytes = ByteBuffer.wrap(config.toString().getBytes(StandardCharsets.US_ASCII));
            while (bytes.hasRemaining()) {
                fileChannel.write(bytes);
            }
            fileChannel.force(true);
        }
        // J1: no "other" access; the group class is the ACL mask under rootless Docker, where the gateway (uid 101)
        // reads this through the folder's ACL entry (development: the backend's own group).
        setOwnerOnly(configFile, "rw-r-----");
    }

    private Path configFolder() throws IOException {
        Path configFolder = storageRootDirectory.resolve(CONFIG_FOLDER).normalize();
        Files.createDirectories(configFolder);
        setOwnerOnly(configFolder, "rwxr-x---");
        return configFolder;
    }

    private static void setOwnerOnly(Path path, String permissions) throws IOException {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(permissions));
        } catch (UnsupportedOperationException notPosix) {
            // Not a POSIX file system: nothing to tighten.
        }
    }

    private void awaitHealthy() {
        long deadlineNanos = System.nanoTime() + HEALTHY_WAIT.toNanos();
        ContainerHealth containerHealth = workspaceContainerRuntime.containerHealth(gatewayContainerId);
        while (containerHealth == ContainerHealth.STARTING && System.nanoTime() < deadlineNanos) {
            sleep();
            containerHealth = workspaceContainerRuntime.containerHealth(gatewayContainerId);
        }
        if (containerHealth != ContainerHealth.HEALTHY) {
            throw new WorkspaceContainerRuntimeException("The preview gateway did not become healthy");
        }
    }

    /**
     * Until the gateway answers with the generation just written (an invalid config is never applied). A NEW
     * connection per check: after a reload, a kept-alive connection may still be served by an old nginx worker.
     */
    private void awaitGeneration(PreviewGatewayEndpoint previewGatewayEndpoint, boolean reloadAgainWhileWaiting) {
        String expected = Long.toString(generation);
        long startNanos = System.nanoTime();
        long deadlineNanos = startNanos + GENERATION_WAIT.toNanos();
        long nextReloadNanos = startNanos + RELOAD_RETRY_EVERY.toNanos();
        while (System.nanoTime() < deadlineNanos) {
            if (expected.equals(readGeneration(previewGatewayEndpoint))) {
                return;
            }
            // A reload that could not read the file keeps the OLD config: ask again rather than leave it in place.
            if (reloadAgainWhileWaiting && System.nanoTime() >= nextReloadNanos) {
                workspaceContainerRuntime.reloadInfrastructureContainer(gatewayContainerId);
                nextReloadNanos = System.nanoTime() + RELOAD_RETRY_EVERY.toNanos();
            }
            sleep();
        }
        throw new WorkspaceContainerRuntimeException("The preview gateway did not apply its configuration");
    }

    /** @return the generation the gateway answers with, or null (not listening, refused, unreadable) */
    private static String readGeneration(PreviewGatewayEndpoint previewGatewayEndpoint) {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), previewGatewayEndpoint.hostPort())) {
            socket.setSoTimeout(2_000);
            socket.getOutputStream().write(("GET " + GENERATION_PATH + " HTTP/1.1\r\nHost: preview-gateway\r\n"
                    + KEY_HEADER + ": " + previewGatewayEndpoint.key() + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            String response = new String(socket.getInputStream().readNBytes(4096), StandardCharsets.US_ASCII);
            int bodyStart = response.indexOf("\r\n\r\n");
            if (!response.startsWith("HTTP/1.1 200") || bodyStart < 0) {
                return null;
            }
            return response.substring(bodyStart + 4).trim();
        } catch (IOException notYet) {
            return null;
        }
    }

    private void leaveNetworkIfUnused(String workspaceId) {
        boolean stillUsed = targetsByPreviewId.values().stream()
                .anyMatch(previewTarget -> previewTarget.workspaceId().equals(workspaceId));
        if (!stillUsed && gatewayContainerId != null) {
            workspaceContainerRuntime.disconnectContainerFromNetwork(gatewayContainerId,
                    PackageNetworkNames.workspaceNetworkOf(workspaceId));
        }
    }

    private void removeGatewayContainers() {
        for (WorkspaceContainerSummary oldContainer :
                workspaceContainerRuntime.findInfrastructureContainers(previewProperties.gatewayRole())) {
            workspaceContainerRuntime.removeContainer(oldContainer.containerId());
        }
        gatewayContainerId = null;
        runningEndpoint = null;
    }

    /** Runtime exceptions carry fixed, path-free messages; anything else only its type. */
    private static String safeMessageOf(Exception failure) {
        return failure instanceof WorkspaceContainerRuntimeException ? failure.getMessage() : failure.getClass().getSimpleName();
    }

    private static boolean isIpv4(String address) {
        java.util.regex.Matcher matcher = IPV4.matcher(address);
        if (!matcher.matches()) {
            return false;
        }
        for (int group = 1; group <= 4; group++) {
            if (Integer.parseInt(matcher.group(group)) > 255) {
                return false;
            }
        }
        return true;
    }

    private static void sleep() {
        try {
            Thread.sleep(POLL_INTERVAL);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Targets currently allowed (tests). */
    List<PreviewTarget> allowedTargets() {
        return withLock(() -> new ArrayList<>(targetsByPreviewId.values()));
    }

    private interface LockedWork<T> {
        T run() throws IOException;
    }

    private <T> T withLock(LockedWork<T> lockedWork) {
        gatewayLock.lock();
        try {
            return lockedWork.run();
        } catch (IOException ioFailure) {
            throw new PreviewGatewayUnavailableException("The preview could not be prepared. Try again.", false);
        } finally {
            gatewayLock.unlock();
        }
    }
}
