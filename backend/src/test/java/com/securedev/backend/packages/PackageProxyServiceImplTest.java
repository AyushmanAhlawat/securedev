package com.securedev.backend.packages;

import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.runtime.ContainerHealth;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.runtime.InfrastructureContainerSpec;
import com.securedev.backend.runtime.ManagedNetworkSummary;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Feature I2 (P.4) with an in-memory Docker: networks, the two proxies, their lockdown, reconnecting the
 * gateway to workspace networks, and restarting an unhealthy proxy.
 */
class PackageProxyServiceImplTest {

    @TempDir
    Path temporaryDirectory;

    private FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime;
    private AuditService auditService;
    private Path storageRoot;

    @BeforeEach
    void freshDocker() {
        fakeWorkspaceContainerRuntime = new FakeWorkspaceContainerRuntime();
        auditService = mock(AuditService.class);
        storageRoot = temporaryDirectory.resolve("package-store");
    }

    private PackageProxyServiceImpl packageProxyService(boolean enabled) {
        WorkspaceRuntimeProperties workspaceRuntimeProperties = new WorkspaceRuntimeProperties(
                "unix:///var/run/docker.sock", "securedev-base:1", "securedev-base-tauri:1", 1.0, 2_147_483_648L, 256,
                Duration.ofMinutes(30), 3, temporaryDirectory.resolve("workspaces").toString(),
                temporaryDirectory.resolve("workspace-caches").toString(),
                temporaryDirectory.resolve("toolchain-store").toString(),
                List.of(temporaryDirectory.resolve("git-stores").toString()));
        PackageProxyProperties packageProxyProperties = new PackageProxyProperties(enabled,
                "securedev-package-gateway:1", "securedev-npm-proxy:1", storageRoot.toString(), 1.0, 268_435_456L,
                1.0, 1_073_741_824L, 256, 50, 300, 128, "20g", Duration.ofDays(30), Duration.ofSeconds(30));
        return new PackageProxyServiceImpl(packageProxyProperties, fakeWorkspaceContainerRuntime,
                new WorkspaceContainerSpecFactoryImpl(workspaceRuntimeProperties, TestCompanies.runtimeFolders(workspaceRuntimeProperties)), auditService);
    }

    @Test
    void startCreatesTheNetworksAndBothLockedDownProxies() {
        assertTrue(packageProxyService(true).ensurePackageProxiesRunning());

        Map<String, ManagedNetworkSummary> networks = networksByName();
        assertFalse(networks.get(PackageNetworkNames.EGRESS_NETWORK).internal(), "egress has internet");
        assertTrue(networks.get(PackageNetworkNames.PACKAGES_BACKEND_NETWORK).internal());

        InfrastructureContainerSpec gatewaySpec = specOf(PackageNetworkNames.GATEWAY_ROLE);
        InfrastructureContainerSpec npmProxySpec = specOf(PackageNetworkNames.NPM_PROXY_ROLE);
        for (InfrastructureContainerSpec proxySpec : List.of(gatewaySpec, npmProxySpec)) {
            assertFalse(proxySpec.containerUser().startsWith("0"), "never root");
            assertEquals(List.of("ALL"), proxySpec.droppedCapabilities());
            assertEquals(List.of("no-new-privileges:true"), proxySpec.securityOptions());
            assertEquals("securedev", proxySpec.labels().get(WorkspaceContainerLabels.MANAGED_BY));
            assertEquals(proxySpec.role(), proxySpec.labels().get(WorkspaceContainerLabels.ROLE));
            assertEquals(1, proxySpec.mounts().size(), "only the storage folder is writable");
            assertTrue(proxySpec.mounts().getFirst().hostPath().startsWith(realPathOf(storageRoot)));
            assertTrue(proxySpec.memoryBytes() > 0 && proxySpec.nanoCpus() > 0 && proxySpec.pidsLimit() > 0);
            assertEquals(proxySpec.memoryBytes(), proxySpec.memorySwapBytes(), "no swap");
        }
        assertEquals("101", gatewaySpec.containerUser());
        assertEquals(Map.of("net.ipv4.ip_unprivileged_port_start", "0"), gatewaySpec.sysctls());
        assertTrue(gatewaySpec.environment().containsAll(List.of("GATEWAY_REQUESTS_PER_SECOND=50",
                "GATEWAY_REQUEST_BURST=300", "GATEWAY_CONNECTIONS_PER_SOURCE=128")));
        assertEquals("10001", npmProxySpec.containerUser());
        assertEquals(Map.of(), npmProxySpec.sysctls());
        assertTrue(Files.isDirectory(storageRoot.resolve("gateway/logs")));
        assertTrue(Files.isDirectory(storageRoot.resolve("npm")));

        String gatewayId = idOf(PackageNetworkNames.GATEWAY_ROLE);
        String npmProxyId = idOf(PackageNetworkNames.NPM_PROXY_ROLE);
        assertEquals(Set.of(gatewayId, npmProxyId),
                fakeWorkspaceContainerRuntime.connectedContainerIds(PackageNetworkNames.EGRESS_NETWORK));
        assertEquals(Set.of(gatewayId, npmProxyId),
                fakeWorkspaceContainerRuntime.connectedContainerIds(PackageNetworkNames.PACKAGES_BACKEND_NETWORK));
        assertEquals(Set.of("verdaccio"),
                fakeWorkspaceContainerRuntime.aliasesOf(npmProxyId, PackageNetworkNames.PACKAGES_BACKEND_NETWORK));
        verify(auditService).recordAuditEvent(AuditEventType.PACKAGE_PROXY_STARTED, null, null,
                "package-gateway (securedev-package-gateway:1)");
        verify(auditService).recordAuditEvent(AuditEventType.PACKAGE_PROXY_STARTED, null, null,
                "npm-proxy (securedev-npm-proxy:1)");
    }

    @Test
    void aRestartedGatewayIsPackagesAgainInEveryWorkspaceNetwork() {
        PackageProxyServiceImpl packageProxyService = packageProxyService(true);
        packageProxyService.ensurePackageProxiesRunning();
        fakeWorkspaceContainerRuntime.createNetwork("securedev-ws-a1", true,
                Map.of(WorkspaceContainerLabels.ROLE, PackageNetworkNames.WORKSPACE_NETWORK_ROLE,
                        WorkspaceContainerLabels.WORKSPACE_ID, "ws-a1"));
        fakeWorkspaceContainerRuntime.createNetwork("securedev-other", true, Map.of(WorkspaceContainerLabels.ROLE, "other"));
        String firstGatewayId = idOf(PackageNetworkNames.GATEWAY_ROLE);

        fakeWorkspaceContainerRuntime.setContainerHealth(firstGatewayId, ContainerHealth.UNHEALTHY);
        assertEquals(1, packageProxyService.restartUnhealthyPackageProxies());

        String newGatewayId = idOf(PackageNetworkNames.GATEWAY_ROLE);
        assertFalse(newGatewayId.equals(firstGatewayId), "a fresh container");
        assertTrue(fakeWorkspaceContainerRuntime.findContainer(firstGatewayId).isEmpty(), "the old one is removed");
        assertEquals(Set.of("packages"), fakeWorkspaceContainerRuntime.aliasesOf(newGatewayId, "securedev-ws-a1"));
        assertTrue(fakeWorkspaceContainerRuntime.connectedContainerIds("securedev-other").isEmpty());
        assertEquals(newGatewayId, packageProxyService.findPackageGatewayContainerId().orElseThrow());
        verify(auditService).recordAuditEvent(AuditEventType.PACKAGE_PROXY_UNHEALTHY, null, null,
                "package-gateway: UNHEALTHY");
        assertEquals(0, packageProxyService.restartUnhealthyPackageProxies(), "healthy now");
    }

    @Test
    void aStoppedOrMissingProxyIsRestarted() {
        PackageProxyServiceImpl packageProxyService = packageProxyService(true);
        packageProxyService.ensurePackageProxiesRunning();
        fakeWorkspaceContainerRuntime.removeContainer(idOf(PackageNetworkNames.NPM_PROXY_ROLE));

        assertEquals(1, packageProxyService.restartUnhealthyPackageProxies());
        assertEquals(1, fakeWorkspaceContainerRuntime.findInfrastructureContainers(PackageNetworkNames.NPM_PROXY_ROLE).size());
        verify(auditService).recordAuditEvent(AuditEventType.PACKAGE_PROXY_UNHEALTHY, null, null, "npm-proxy: MISSING");
    }

    @Test
    void disabledMeansNoNetworksAndNoContainers() {
        PackageProxyServiceImpl packageProxyService = packageProxyService(false);

        assertFalse(packageProxyService.ensurePackageProxiesRunning());
        assertEquals(0, packageProxyService.restartUnhealthyPackageProxies());
        assertTrue(fakeWorkspaceContainerRuntime.findManagedNetworks().isEmpty());
        assertTrue(fakeWorkspaceContainerRuntime.findManagedContainers().isEmpty());
        verify(auditService, never()).recordAuditEvent(eq(AuditEventType.PACKAGE_PROXY_STARTED), any(), any(), any());
    }

    private static Path realPathOf(Path path) {
        try {
            return path.toRealPath();
        } catch (java.io.IOException ioException) {
            throw new IllegalStateException(ioException);
        }
    }

    private Map<String, ManagedNetworkSummary> networksByName() {
        return fakeWorkspaceContainerRuntime.findManagedNetworks().stream()
                .collect(java.util.stream.Collectors.toMap(ManagedNetworkSummary::networkName, network -> network));
    }

    private InfrastructureContainerSpec specOf(String role) {
        return fakeWorkspaceContainerRuntime.infrastructureSpecsById().get(idOf(role));
    }

    private String idOf(String role) {
        return fakeWorkspaceContainerRuntime.findInfrastructureContainers(role).getFirst().containerId();
    }
}
