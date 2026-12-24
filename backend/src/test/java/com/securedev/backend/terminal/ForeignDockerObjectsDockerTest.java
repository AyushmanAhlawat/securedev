package com.securedev.backend.terminal;

import com.securedev.backend.company.TestCompanies;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.HostConfig;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.packages.PackageNetworkNames;
import com.securedev.backend.packages.PackageProxyProperties;
import com.securedev.backend.packages.PackageProxyService;
import com.securedev.backend.packages.WorkspacePackageNetworkServiceImpl;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.DockerWorkspaceContainerRuntime;
import com.securedev.backend.runtime.RuntimeInstanceProperties;
import com.securedev.backend.runtime.WorkspaceCacheStore;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.runtime.WorkspaceContainerSpec;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceContainerSummary;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import com.securedev.backend.toolchain.ProjectToolchainService;
import com.securedev.backend.workspace.WorkspaceService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * I2-B1 against REAL Docker: SecureDev only ever touches Docker objects labelled with ITS instance id.
 * Containers and networks of another instance, or unlabelled ones (an installation from before instance labels,
 * e.g. the developer's live app), are invisible: never inspected as ours, stopped, removed or reaped as orphans,
 * even when they look exactly like orphans of a deleted workspace. A positive control proves the cleanup does
 * remove this instance's own orphans.
 */
@EnabledIf("com.securedev.backend.runtime.DockerTestSupport#dockerWithBaseImageAvailable")
class ForeignDockerObjectsDockerTest {


    private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 6);
    private static final String FOREIGN_WORKSPACE = "ws-foreign" + RUN_ID;
    private static final String LEGACY_WORKSPACE = "ws-legacy" + RUN_ID;
    private static final String OWN_ORPHAN_WORKSPACE = "ws-ownorph" + RUN_ID;

    private static DockerClient dockerClient;
    private static final List<String> createdContainerIds = new ArrayList<>();
    private static final List<String> createdNetworkNames = new ArrayList<>();
    private static String foreignContainerId;
    private static String legacyContainerId;

    @BeforeAll
    static void foreignAndLegacyObjectsThatLookLikeOrphans() {
        dockerClient = DockerTestSupport.createDockerClient();
        foreignContainerId = createRawContainer(FOREIGN_WORKSPACE, "other-installation-" + RUN_ID);
        legacyContainerId = createRawContainer(LEGACY_WORKSPACE, null);
        createRawNetwork(FOREIGN_WORKSPACE, "other-installation-" + RUN_ID);
        createRawNetwork(LEGACY_WORKSPACE, null);
    }

    @AfterAll
    static void removeEverythingThisTestCreated() throws java.io.IOException {
        for (String containerId : createdContainerIds) {
            try {
                dockerClient.removeContainerCmd(containerId).withForce(true).exec();
            } catch (NotFoundException alreadyGone) {
                // fine
            }
        }
        for (String networkName : createdNetworkNames) {
            dockerClient.listNetworksCmd().withNameFilter(networkName).exec().stream()
                    .filter(network -> networkName.equals(network.getName()))
                    .forEach(network -> dockerClient.removeNetworkCmd(network.getId()).exec());
        }
        dockerClient.close();
    }

    @Test
    void theRuntimeNeverSeesOrTouchesAnotherInstancesOrUnlabelledObjects() {
        WorkspaceContainerRuntime testRuntime = runtimeFor(DockerTestSupport.testRuntimeInstance());

        assertTrue(testRuntime.findContainer(foreignContainerId).isEmpty());
        assertTrue(testRuntime.findContainer(legacyContainerId).isEmpty());
        assertTrue(testRuntime.findWorkspaceContainers(1L, FOREIGN_WORKSPACE).isEmpty());
        assertFalse(idsOf(testRuntime.findManagedContainers()).contains(foreignContainerId));
        assertFalse(idsOf(testRuntime.findManagedContainers()).contains(legacyContainerId));
        testRuntime.stopContainer(foreignContainerId);
        testRuntime.removeContainer(foreignContainerId);
        testRuntime.removeContainer(legacyContainerId);
        assertTrue(containerExists(foreignContainerId), "another instance's container is never removed");
        assertTrue(containerExists(legacyContainerId), "an unlabelled container is never removed");

        List<String> visibleNetworks = testRuntime.findManagedNetworks().stream()
                .map(network -> network.networkName()).toList();
        assertFalse(visibleNetworks.contains(networkOf(FOREIGN_WORKSPACE)));
        assertFalse(visibleNetworks.contains(networkOf(LEGACY_WORKSPACE)));
        assertThrows(WorkspaceContainerRuntimeException.class, () -> testRuntime.removeNetwork(networkOf(FOREIGN_WORKSPACE)));
        assertThrows(WorkspaceContainerRuntimeException.class, () -> testRuntime.removeNetwork(networkOf(LEGACY_WORKSPACE)));
        assertThrows(WorkspaceContainerRuntimeException.class,
                () -> testRuntime.createNetwork(networkOf(FOREIGN_WORKSPACE), true, Map.of()), "never taken over");
        assertTrue(networkExists(networkOf(FOREIGN_WORKSPACE)));
        assertTrue(networkExists(networkOf(LEGACY_WORKSPACE)));
    }

    @Test
    void theReapersOrphanCleanupRemovesOnlyThisInstancesOrphans() {
        WorkspaceContainerRuntime testRuntime = runtimeFor(DockerTestSupport.testRuntimeInstance());
        // Positive control: an orphan (workspace gone) of THIS instance: a container and a network.
        String ownOrphanContainerId = testRuntime.createContainer(rawWorkspaceSpec(OWN_ORPHAN_WORKSPACE));
        createdContainerIds.add(ownOrphanContainerId);
        createdNetworkNames.add(networkOf(OWN_ORPHAN_WORKSPACE));
        testRuntime.createNetwork(networkOf(OWN_ORPHAN_WORKSPACE), true, Map.of(
                WorkspaceContainerLabels.ROLE, PackageNetworkNames.WORKSPACE_NETWORK_ROLE,
                WorkspaceContainerLabels.WORKSPACE_ID, OWN_ORPHAN_WORKSPACE));

        WorkspaceService noWorkspaceExists = mock(WorkspaceService.class);
        when(noWorkspaceExists.existsWorkspace(anyString())).thenReturn(false);
        WorkspaceContainerService workspaceContainerService = containerServiceFor(testRuntime, noWorkspaceExists);

        assertEquals(1, workspaceContainerService.removeOrphanedWorkspaceContainers(), "only its own orphan");
        assertEquals(1, workspaceContainerService.removeOrphanedWorkspaceNetworks(), "only its own orphan network");
        assertFalse(containerExists(ownOrphanContainerId));
        assertFalse(networkExists(networkOf(OWN_ORPHAN_WORKSPACE)));
        assertTrue(containerExists(foreignContainerId));
        assertTrue(containerExists(legacyContainerId));
        assertTrue(networkExists(networkOf(FOREIGN_WORKSPACE)));
        assertTrue(networkExists(networkOf(LEGACY_WORKSPACE)));
    }

    @Test
    void adoptionIsOnlyForUnlabelledObjectsNeverForAnotherInstance() {
        WorkspaceContainerRuntime adoptingRuntime = runtimeFor(
                new RuntimeInstanceProperties("test-adopt-" + RUN_ID, true));

        assertTrue(adoptingRuntime.findContainer(legacyContainerId).isPresent(), "an old unlabelled object is adopted");
        assertTrue(adoptingRuntime.findContainer(foreignContainerId).isEmpty(), "another instance's never is");
    }

    // ---------- helpers ----------

    private static WorkspaceContainerRuntime runtimeFor(RuntimeInstanceProperties runtimeInstanceProperties) {
        return new DockerWorkspaceContainerRuntime(workspaceRuntimeProperties(), runtimeInstanceProperties);
    }

    private static WorkspaceRuntimeProperties workspaceRuntimeProperties() {
        return new WorkspaceRuntimeProperties(DockerTestSupport.dockerHost(), DockerTestSupport.BASE_IMAGE,
                "securedev-base-tauri:1", 0.5, 268_435_456L, 64, Duration.ofMinutes(30), 3, "itest-workspaces",
                "itest-caches", "itest-toolchains", List.of());
    }

    private static WorkspaceContainerService containerServiceFor(WorkspaceContainerRuntime runtime,
                                                                 WorkspaceService workspaceService) {
        PackageProxyProperties packageProxyProperties = new PackageProxyProperties(true, "g", "n", "itest-package-store",
                1.0, 1L, 1.0, 1L, 1, 50, 300, 128, "1g", "1g", Duration.ofDays(30), Duration.ofSeconds(30));
        return new WorkspaceContainerServiceImpl(workspaceService, mock(ProjectToolchainService.class),
                mock(WorkspaceContainerRepository.class), new WorkspaceContainerSpecFactoryImpl(workspaceRuntimeProperties(), TestCompanies.runtimeFolders(workspaceRuntimeProperties())),
                runtime, mock(AuditService.class),
                new WorkspacePackageNetworkServiceImpl(packageProxyProperties, mock(PackageProxyService.class), runtime, TestCompanies.fixedContext(1L)),
                mock(WorkspaceCacheStore.class), mock(com.securedev.backend.projectservices.WorkspaceServicesRunner.class),
                mock(com.securedev.backend.projectservices.WorkspaceSetupRunner.class),
                mock(org.springframework.transaction.PlatformTransactionManager.class), event -> { },
                new PassThroughWorkTreeGuard(), TestCompanies.fixedContext(1L));
    }

    /** Never started, no mounts, no network: only its labels matter here. */
    private static WorkspaceContainerSpec rawWorkspaceSpec(String workspaceId) {
        return new WorkspaceContainerSpec("securedev-" + workspaceId, DockerTestSupport.BASE_IMAGE, workspaceId,
                "1000:1000", "/tmp", List.of("sleep", "infinity"), List.of(),
                Map.of(WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                        WorkspaceContainerLabels.KIND, WorkspaceContainerLabels.KIND_WORKSPACE,
                        WorkspaceContainerLabels.WORKSPACE_ID, workspaceId),
                List.of(), Map.of(), "none", true, List.of("ALL"), List.of("no-new-privileges:true"),
                100_000_000L, 67_108_864L, 67_108_864L, 16);
    }

    /** Straight through docker-java: labels exactly as another (or an older) installation would have set them. */
    private static String createRawContainer(String workspaceId, String instanceId) {
        Map<String, String> labels = new HashMap<>(Map.of(
                WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                WorkspaceContainerLabels.KIND, WorkspaceContainerLabels.KIND_WORKSPACE,
                WorkspaceContainerLabels.WORKSPACE_ID, workspaceId));
        if (instanceId != null) {
            labels.put(WorkspaceContainerLabels.INSTANCE, instanceId);
        }
        String containerId = dockerClient.createContainerCmd(DockerTestSupport.BASE_IMAGE)
                .withName("securedev-" + workspaceId)
                .withCmd("sleep", "infinity")
                .withLabels(labels)
                .withHostConfig(HostConfig.newHostConfig().withNetworkMode("none"))
                .exec().getId();
        createdContainerIds.add(containerId);
        return containerId;
    }

    private static void createRawNetwork(String workspaceId, String instanceId) {
        Map<String, String> labels = new HashMap<>(Map.of(
                WorkspaceContainerLabels.MANAGED_BY, WorkspaceContainerLabels.MANAGED_BY_VALUE,
                WorkspaceContainerLabels.ROLE, PackageNetworkNames.WORKSPACE_NETWORK_ROLE,
                WorkspaceContainerLabels.WORKSPACE_ID, workspaceId));
        if (instanceId != null) {
            labels.put(WorkspaceContainerLabels.INSTANCE, instanceId);
        }
        dockerClient.createNetworkCmd().withName(networkOf(workspaceId)).withInternal(true).withLabels(labels).exec();
        createdNetworkNames.add(networkOf(workspaceId));
    }

    private static String networkOf(String workspaceId) {
        return PackageNetworkNames.workspaceNetworkOf(workspaceId);
    }

    private static boolean containerExists(String containerId) {
        try {
            dockerClient.inspectContainerCmd(containerId).exec();
            return true;
        } catch (NotFoundException gone) {
            return false;
        }
    }

    private static boolean networkExists(String networkName) {
        return dockerClient.listNetworksCmd().withNameFilter(networkName).exec().stream()
                .anyMatch(network -> networkName.equals(network.getName()));
    }

    private static List<String> idsOf(List<WorkspaceContainerSummary> containers) {
        return containers.stream().map(WorkspaceContainerSummary::containerId).toList();
    }
}
