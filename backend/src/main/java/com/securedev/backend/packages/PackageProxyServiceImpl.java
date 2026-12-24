package com.securedev.backend.packages;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

@Service
public class PackageProxyServiceImpl implements PackageProxyService {

    private static final Logger LOGGER = LoggerFactory.getLogger(PackageProxyServiceImpl.class);

    /** The images' own non-root users (see docker/package-gateway and docker/npm-proxy). */
    static final String GATEWAY_CONTAINER_USER = "101";
    static final String NPM_PROXY_CONTAINER_USER = "10001";
    static final String GATEWAY_STORAGE_CONTAINER_PATH = "/var/cache/securedev-gateway";
    static final String NPM_PROXY_STORAGE_CONTAINER_PATH = "/verdaccio/storage";
    static final String GATEWAY_STORAGE_FOLDER = "gateway";
    static final String NPM_PROXY_STORAGE_FOLDER = "npm";
    private static final Duration HEALTHY_WAIT = Duration.ofSeconds(90);
    private static final Duration HEALTH_POLL_INTERVAL = Duration.ofMillis(500);

    private final PackageProxyProperties packageProxyProperties;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final WorkspaceContainerSpecFactory workspaceContainerSpecFactory;
    private final AuditService auditService;
    private final Clock clock;
    private final Path storageRootDirectory;
    /** Start, restart and health checks never overlap. */
    private final ReentrantLock proxyLock = new ReentrantLock();
    private volatile boolean proxiesStarted;
    private volatile Instant lastHealthCheckAt = Instant.EPOCH;

    public PackageProxyServiceImpl(PackageProxyProperties packageProxyProperties,
                                   WorkspaceContainerRuntime workspaceContainerRuntime,
                                   WorkspaceContainerSpecFactory workspaceContainerSpecFactory,
                                   AuditService auditService) {
        this(packageProxyProperties, workspaceContainerRuntime, workspaceContainerSpecFactory, auditService,
                Clock.systemUTC());
    }

    @Autowired
    public PackageProxyServiceImpl(PackageProxyProperties packageProxyProperties,
                                   WorkspaceContainerRuntime workspaceContainerRuntime,
                                   WorkspaceContainerSpecFactory workspaceContainerSpecFactory,
                                   AuditService auditService, InstallerEgress installerEgress) {
        this(packageProxyProperties, workspaceContainerRuntime, workspaceContainerSpecFactory, auditService,
                Clock.systemUTC());
        this.installerEgress = installerEgress;
    }

    PackageProxyServiceImpl(PackageProxyProperties packageProxyProperties,
                            WorkspaceContainerRuntime workspaceContainerRuntime,
                            WorkspaceContainerSpecFactory workspaceContainerSpecFactory,
                            AuditService auditService, Clock clock) {
        this.packageProxyProperties = packageProxyProperties;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.workspaceContainerSpecFactory = workspaceContainerSpecFactory;
        this.auditService = auditService;
        this.clock = clock;
        this.storageRootDirectory = Paths.get(packageProxyProperties.storageRootDirectory()).toAbsolutePath().normalize();
    }

    /** In the background: the app is usable (without package installs) even while Docker is slow or down. */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (!packageProxyProperties.enabled()) {
            LOGGER.info("Package proxies are disabled (securedev.packages.enabled=false)");
            return;
        }
        Thread.ofVirtual().name("package-proxy-start").start(this::ensurePackageProxiesRunning);
    }

    /** Runs often; acts only every securedev.packages.health-check-interval, after the first start. */
    @Scheduled(fixedDelay = 10_000, initialDelay = 60_000)
    public void checkPackageProxiesOnSchedule() {
        Instant now = clock.instant();
        if (!proxiesStarted || now.isBefore(lastHealthCheckAt.plus(packageProxyProperties.healthCheckInterval()))) {
            return;
        }
        lastHealthCheckAt = now;
        restartUnhealthyPackageProxies();
    }

    @Override
    public boolean ensurePackageProxiesRunning() {
        if (!packageProxyProperties.enabled()) {
            return false;
        }
        return withProxyLock(() -> {
            try {
                workspaceContainerRuntime.createNetwork(PackageNetworkNames.EGRESS_NETWORK, false,
                        Map.of(WorkspaceContainerLabels.ROLE, PackageNetworkNames.EGRESS_ROLE));
                workspaceContainerRuntime.createNetwork(PackageNetworkNames.PACKAGES_BACKEND_NETWORK, true,
                        Map.of(WorkspaceContainerLabels.ROLE, PackageNetworkNames.PACKAGES_BACKEND_ROLE));
                // Verdaccio first: the gateway resolves "verdaccio" per request, but should find it at once.
                startProxy(PackageNetworkNames.NPM_PROXY_ROLE);
                startProxy(PackageNetworkNames.GATEWAY_ROLE);
                proxiesStarted = true;
                return awaitHealthy(PackageNetworkNames.NPM_PROXY_ROLE) & awaitHealthy(PackageNetworkNames.GATEWAY_ROLE);
            } catch (WorkspaceContainerRuntimeException | WorkspaceContainerSpecRefusedException | IOException startFailure) {
                LOGGER.warn("Package proxies not started ({}: {})", startFailure.getClass().getSimpleName(),
                        startFailure instanceof IOException ? "storage folder" : startFailure.getMessage());
                return false;
            }
        });
    }

    @Override
    public int restartUnhealthyPackageProxies() {
        if (!packageProxyProperties.enabled()) {
            return 0;
        }
        return withProxyLock(() -> {
            int restartedCount = 0;
            for (String role : List.of(PackageNetworkNames.NPM_PROXY_ROLE, PackageNetworkNames.GATEWAY_ROLE)) {
                try {
                    ContainerHealth containerHealth = healthOf(role);
                    if (containerHealth == ContainerHealth.HEALTHY || containerHealth == ContainerHealth.STARTING) {
                        continue;
                    }
                    // Shared by every company: a system event (O1-B2).
                    auditService.recordSystemAuditEvent(AuditEventType.PACKAGE_PROXY_UNHEALTHY,
                            role + ": " + containerHealth);
                    LOGGER.warn("Package proxy {} is {}: restarting it", role, containerHealth);
                    startProxy(role);
                    awaitHealthy(role);
                    restartedCount++;
                } catch (WorkspaceContainerRuntimeException | WorkspaceContainerSpecRefusedException | IOException restartFailure) {
                    LOGGER.warn("Package proxy {} not restarted ({})", role, restartFailure.getClass().getSimpleName());
                }
            }
            return restartedCount;
        });
    }

    @Override
    public Optional<String> findPackageGatewayContainerId() {
        return workspaceContainerRuntime.findInfrastructureContainers(PackageNetworkNames.GATEWAY_ROLE).stream()
                .filter(WorkspaceContainerSummary::running)
                .map(WorkspaceContainerSummary::containerId)
                .findFirst();
    }

    /** J1.8: the installer's restricted route through the gateway (null = none, e.g. in unit tests). */
    private InstallerEgress installerEgress;

    /** Always a fresh container from the current image and settings; the cache folders survive. */
    private void startProxy(String role) throws IOException {
        for (WorkspaceContainerSummary oldContainer : workspaceContainerRuntime.findInfrastructureContainers(role)) {
            workspaceContainerRuntime.removeContainer(oldContainer.containerId());
        }
        String containerId = workspaceContainerRuntime.startInfrastructureContainer(
                workspaceContainerSpecFactory.createInfrastructureContainerSpec(requestOf(role)));
        workspaceContainerRuntime.connectContainerToNetwork(containerId, PackageNetworkNames.EGRESS_NETWORK, List.of());
        if (PackageNetworkNames.GATEWAY_ROLE.equals(role)) {
            reconnectGatewayToWorkspaceNetworks(containerId);
            if (installerEgress != null) {
                installerEgress.attach(containerId);
            }
        }
    }

    /** After a (re)start the gateway must be "packages" again in every workspace network that still exists. */
    private void reconnectGatewayToWorkspaceNetworks(String gatewayContainerId) {
        for (ManagedNetworkSummary managedNetwork : workspaceContainerRuntime.findManagedNetworks()) {
            if (PackageNetworkNames.WORKSPACE_NETWORK_ROLE.equals(managedNetwork.role())) {
                workspaceContainerRuntime.connectContainerToNetwork(gatewayContainerId, managedNetwork.networkName(),
                        List.of(PackageNetworkNames.GATEWAY_ALIAS));
            }
        }
    }

    private InfrastructureContainerRequest requestOf(String role) throws IOException {
        if (PackageNetworkNames.NPM_PROXY_ROLE.equals(role)) {
            Path npmStorage = createStorageFolder(NPM_PROXY_STORAGE_FOLDER);
            return new InfrastructureContainerRequest(role, packageProxyProperties.npmProxyImage(),
                    NPM_PROXY_CONTAINER_USER, List.of(), storageRootDirectory, npmStorage,
                    NPM_PROXY_STORAGE_CONTAINER_PATH, PackageNetworkNames.PACKAGES_BACKEND_NETWORK,
                    List.of(PackageNetworkNames.NPM_PROXY_ALIAS), packageProxyProperties.npmProxyCpuLimit(),
                    packageProxyProperties.npmProxyMemoryBytes(), packageProxyProperties.pidsLimit(), Map.of());
        }
        Path gatewayStorage = createStorageFolder(GATEWAY_STORAGE_FOLDER);
        Files.createDirectories(gatewayStorage.resolve("logs"));
        Files.createDirectories(gatewayStorage.resolve("crates"));
        Files.createDirectories(gatewayStorage.resolve("maven"));
        if (installerEgress != null) {
            installerEgress.prepare(gatewayStorage);
        }
        return new InfrastructureContainerRequest(role, packageProxyProperties.gatewayImage(),
                GATEWAY_CONTAINER_USER,
                List.of("GATEWAY_REQUESTS_PER_SECOND=" + packageProxyProperties.requestsPerSecond(),
                        "GATEWAY_REQUEST_BURST=" + packageProxyProperties.requestBurst(),
                        "GATEWAY_CONNECTIONS_PER_SOURCE=" + packageProxyProperties.connectionsPerSource(),
                        "GATEWAY_CRATES_CACHE_MAX_SIZE=" + packageProxyProperties.cratesCacheMaxSize(),
                        "GATEWAY_MAVEN_CACHE_MAX_SIZE=" + packageProxyProperties.mavenCacheMaxSize()),
                storageRootDirectory, gatewayStorage, GATEWAY_STORAGE_CONTAINER_PATH,
                PackageNetworkNames.PACKAGES_BACKEND_NETWORK, List.of(), packageProxyProperties.gatewayCpuLimit(),
                packageProxyProperties.gatewayMemoryBytes(), packageProxyProperties.pidsLimit(),
                // nginx runs as uid 101 and must listen on port 80 ("http://packages/").
                Map.of("net.ipv4.ip_unprivileged_port_start", "0"));
    }

    private Path createStorageFolder(String folderName) throws IOException {
        Path storageFolder = storageRootDirectory.resolve(folderName).normalize();
        Files.createDirectories(storageFolder);
        return storageFolder;
    }

    private boolean awaitHealthy(String role) {
        long deadlineNanos = System.nanoTime() + HEALTHY_WAIT.toNanos();
        ContainerHealth containerHealth = healthOf(role);
        while (containerHealth == ContainerHealth.STARTING && System.nanoTime() < deadlineNanos) {
            try {
                Thread.sleep(HEALTH_POLL_INTERVAL);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
            containerHealth = healthOf(role);
        }
        if (containerHealth == ContainerHealth.HEALTHY) {
            auditService.recordSystemAuditEvent(AuditEventType.PACKAGE_PROXY_STARTED,
                    role + " (" + imageOf(role) + ")");
            LOGGER.info("Package proxy {} is healthy", role);
            return true;
        }
        LOGGER.warn("Package proxy {} did not become healthy ({})", role, containerHealth);
        return false;
    }

    private ContainerHealth healthOf(String role) {
        List<WorkspaceContainerSummary> containers = workspaceContainerRuntime.findInfrastructureContainers(role);
        return containers.isEmpty()
                ? ContainerHealth.MISSING
                : workspaceContainerRuntime.containerHealth(containers.getFirst().containerId());
    }

    private String imageOf(String role) {
        return PackageNetworkNames.GATEWAY_ROLE.equals(role)
                ? packageProxyProperties.gatewayImage()
                : packageProxyProperties.npmProxyImage();
    }

    private <T> T withProxyLock(Supplier<T> proxyAction) {
        proxyLock.lock();
        try {
            return proxyAction.get();
        } finally {
            proxyLock.unlock();
        }
    }
}
