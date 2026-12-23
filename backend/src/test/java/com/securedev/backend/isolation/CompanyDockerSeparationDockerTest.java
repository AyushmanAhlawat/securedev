package com.securedev.backend.isolation;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.securedev.backend.company.CompanyFolders;
import com.securedev.backend.company.CompanyFoldersImpl;
import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.packages.PackageProxyProperties;
import com.securedev.backend.packages.PackageProxyService;
import com.securedev.backend.packages.WorkspacePackageNetworkServiceImpl;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.DockerWorkspaceContainerRuntime;
import com.securedev.backend.runtime.ManagedNetworkSummary;
import com.securedev.backend.runtime.WorkspaceContainerImage;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerRequest;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactory;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceContainerSpecRefusedException;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Feature O5, real Docker: two companies' workspace containers and networks, made by the real spec factory, runtime
 * and network service — each labelled with its own company, mounting only its own company folder, on its own
 * internal network; one company's objects are invisible to lookups for the other, and a container of A can never
 * mount B's folder or join B's network. Test objects carry this run's own instance id (never the live ones).
 */
@EnabledIf("com.securedev.backend.runtime.DockerTestSupport#dockerWithBaseImageAvailable")
class CompanyDockerSeparationDockerTest {

    private Path dataRoot;
    private WorkspaceContainerRuntime runtime;
    private WorkspaceContainerSpecFactory specFactory;
    private CompanyFolders companyFolders;
    private final List<String> containerIds = new ArrayList<>();
    private final List<String> networkNames = new ArrayList<>();

    @BeforeEach
    void runtime() throws IOException {
        dataRoot = Files.createTempDirectory("securedev-o5-docker-").toRealPath();
        WorkspaceRuntimeProperties properties = new WorkspaceRuntimeProperties(DockerTestSupport.dockerHost(),
                DockerTestSupport.BASE_IMAGE, "securedev-base-tauri:1", 0.5, 256L * 1024 * 1024, 64,
                Duration.ofMinutes(30), 3, dataRoot.toString(), dataRoot.resolve("caches").toString(),
                Files.createDirectories(dataRoot.resolve("toolchain-store")).toString(), List.of());
        Files.createDirectories(dataRoot.resolve("toolchain-store/linux-test"));
        runtime = new DockerWorkspaceContainerRuntime(properties, DockerTestSupport.testRuntimeInstance());
        companyFolders = new CompanyFoldersImpl(dataRoot.toString(), TestCompanies.fixedContext(1L));
        specFactory = new WorkspaceContainerSpecFactoryImpl(properties, companyFolders);
    }

    @AfterEach
    void removeTestObjects() throws IOException {
        containerIds.forEach(runtime::removeContainer);
        networkNames.forEach(runtime::removeNetwork);
        FileSystemUtils.deleteRecursively(dataRoot);
    }

    @Test
    void eachCompanysContainerAndNetworkAreItsOwn() throws IOException {
        long companyA = ThreadLocalRandom.current().nextLong(1_000_000L, 2_000_000L);
        long companyB = companyA + 1;
        String workspaceA = "ws-itest-a" + UUID.randomUUID().toString().substring(0, 8);
        String workspaceB = "ws-itest-b" + UUID.randomUUID().toString().substring(0, 8);
        Path folderA = workspaceFolder(companyA, workspaceA);
        Path folderB = workspaceFolder(companyB, workspaceB);
        String networkA = network(companyA, workspaceA);
        String networkB = network(companyB, workspaceB);

        // A container of A may never mount B's folder or join B's network.
        assertThrows(WorkspaceContainerSpecRefusedException.class, () -> specFactory.createWorkspaceContainerSpec(
                request(companyA, workspaceA, folderB, networkA)));
        assertThrows(WorkspaceContainerSpecRefusedException.class, () -> specFactory.createWorkspaceContainerSpec(
                request(companyA, workspaceA, folderA, networkB)));

        String containerA = start(request(companyA, workspaceA, folderA, networkA));
        String containerB = start(request(companyB, workspaceB, folderB, networkB));

        assertEquals(List.of(containerA), ids(runtime.findWorkspaceContainers(companyA, workspaceA)));
        assertEquals(List.of(), ids(runtime.findWorkspaceContainers(companyA, workspaceB)), "B's container from A");
        assertEquals(List.of(containerB), ids(runtime.findWorkspaceContainers(companyB, workspaceB)));

        try (DockerClient dockerClient = DockerTestSupport.createDockerClient()) {
            assertOwnedBy(dockerClient.inspectContainerCmd(containerA).exec(), companyA, networkA);
            assertOwnedBy(dockerClient.inspectContainerCmd(containerB).exec(), companyB, networkB);
        }
        for (ManagedNetworkSummary summary : runtime.findManagedNetworks()) {
            if (summary.networkName().equals(networkA) || summary.networkName().equals(networkB)) {
                assertEquals(summary.networkName().equals(networkA) ? companyA : companyB, summary.companyId());
                assertTrue(summary.internal(), "no route out of a workspace network");
            }
        }
        assertEquals(Optional.empty(), runtime.containerAddressOn(containerA, networkB), "A is not on B's network");
        assertEquals(Optional.empty(), runtime.containerAddressOn(containerB, networkA), "B is not on A's network");
    }

    /** Labels, mounts and networks of one container: only its own company's. */
    private void assertOwnedBy(InspectContainerResponse container, long companyId, String networkName) {
        assertEquals(String.valueOf(companyId), container.getConfig().getLabels().get(WorkspaceContainerLabels.COMPANY));
        Path companyRoot = dataRoot.resolve(String.valueOf(companyId));
        Path toolchainStore = dataRoot.resolve("toolchain-store");
        for (InspectContainerResponse.Mount mount : container.getMounts()) {
            Path source = Path.of(mount.getSource());
            assertTrue(source.startsWith(companyRoot) || source.startsWith(toolchainStore),
                    "mount outside the company folder: " + mount.getDestination());
        }
        assertEquals(List.of(networkName), List.copyOf(container.getNetworkSettings().getNetworks().keySet()));
    }

    private Path workspaceFolder(long companyId, String workspaceId) throws IOException {
        Files.createDirectories(companyFolders.folderOf(companyId, CompanyFolders.WORKSPACE_CACHES).resolve(workspaceId));
        return Files.createDirectories(companyFolders.folderOf(companyId, CompanyFolders.WORKSPACES).resolve(workspaceId));
    }

    private String network(long companyId, String workspaceId) {
        PackageProxyProperties packageProxyProperties = mock(PackageProxyProperties.class);
        when(packageProxyProperties.enabled()).thenReturn(true);
        PackageProxyService packageProxyService = mock(PackageProxyService.class);
        when(packageProxyService.findPackageGatewayContainerId()).thenReturn(Optional.empty());
        String networkName = new WorkspacePackageNetworkServiceImpl(packageProxyProperties, packageProxyService, runtime,
                TestCompanies.fixedContext(companyId)).prepareWorkspaceNetwork(workspaceId).orElseThrow();
        networkNames.add(networkName);
        return networkName;
    }

    private WorkspaceContainerRequest request(long companyId, String workspaceId, Path folder, String networkName) {
        return new WorkspaceContainerRequest(companyId, workspaceId, folder, WorkspaceContainerImage.BASE,
                dataRoot.resolve("toolchain-store/linux-test"), List.of(), networkName);
    }

    private String start(WorkspaceContainerRequest request) {
        String containerId = runtime.createContainer(specFactory.createWorkspaceContainerSpec(request));
        containerIds.add(containerId);
        runtime.startContainer(containerId);
        return containerId;
    }

    private static List<String> ids(List<com.securedev.backend.runtime.WorkspaceContainerSummary> summaries) {
        return summaries.stream().map(com.securedev.backend.runtime.WorkspaceContainerSummary::containerId).toList();
    }
}
