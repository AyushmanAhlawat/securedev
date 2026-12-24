package com.securedev.backend.terminal;

import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.packages.PackageNetworkNames;
import com.securedev.backend.packages.PackageProxyProperties;
import com.securedev.backend.packages.PackageProxyService;
import com.securedev.backend.packages.PackageProxyServiceImpl;
import com.securedev.backend.packages.WorkspacePackageNetworkServiceImpl;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectMemberRole;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.runtime.ManagedNetworkSummary;
import com.securedev.backend.runtime.WorkspaceCacheStoreImpl;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerSpec;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import com.securedev.backend.toolchain.ProjectToolchainService;
import com.securedev.backend.toolchain.WorkspaceToolchainLayout;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Feature I2 (P.6, P.7) with an in-memory Docker: each workspace container gets its OWN internal network shared
 * only with the package gateway ("packages"), the package-manager settings, and a Cargo source replacement; the
 * network goes with the workspace, and the reaper removes only orphan workspace networks.
 */
class WorkspacePackageNetworkTest {

    private final Long companyId = 1L;

    private static final String WORKSPACE_A = "ws-neta1234";
    private static final String WORKSPACE_B = "ws-netb1234";
    private static final Long OWNER_ID = 7L;
    private static final Long MEMBER_ID = 8L;
    private static final Long SHARED_PROJECT_ID = 2L;

    @TempDir
    Path temporaryDirectory;

    private final WorkspaceService workspaceService = mock(WorkspaceService.class);
    private final ProjectToolchainService projectToolchainService = mock(ProjectToolchainService.class);
    private final WorkspaceContainerRepository workspaceContainerRepository = mock(WorkspaceContainerRepository.class);
    private final Map<String, WorkspaceContainer> savedWorkspaceContainers = new ConcurrentHashMap<>();
    private final Set<String> existingWorkspaceIds = ConcurrentHashMap.newKeySet();
    private final FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime = new FakeWorkspaceContainerRuntime();
    private Path cacheRoot;
    private PackageProxyService packageProxyService;
    private WorkspaceContainerService workspaceContainerService;

    @BeforeEach
    void projectWithTwoWorkspacesAndRunningProxies() throws IOException {
        Path rootDirectory = temporaryDirectory.toRealPath();
        cacheRoot = rootDirectory.resolve("caches");
        WorkspaceRuntimeProperties workspaceRuntimeProperties = new WorkspaceRuntimeProperties(
                "unix:///var/run/docker.sock", "securedev-base:1", "securedev-base-tauri:1", 1.0, 2_147_483_648L,
                256, Duration.ofMinutes(30), 3, rootDirectory.resolve("workspaces").toString(), cacheRoot.toString(),
                rootDirectory.resolve("toolchain-store").toString(), List.of(rootDirectory.resolve("git-stores").toString()));
        for (String workspaceId : List.of(WORKSPACE_A, WORKSPACE_B)) {
            Long userId = WORKSPACE_A.equals(workspaceId) ? OWNER_ID : MEMBER_ID;
            Path workspaceDirectory = Files.createDirectories(rootDirectory.resolve("workspaces").resolve(workspaceId));
            when(workspaceService.requireWorkspaceAccess(userId, workspaceId)).thenReturn(new WorkspaceAccessContext(
                    workspaceId, workspaceDirectory, new ProjectAccessGrant(SHARED_PROJECT_ID, userId,
                    WORKSPACE_A.equals(workspaceId) ? ProjectMemberRole.OWNER : ProjectMemberRole.MEMBER,
                    WORKSPACE_A.equals(workspaceId) ? null : "frontend")));
            existingWorkspaceIds.add(workspaceId);
        }
        when(workspaceService.existsWorkspace(anyString()))
                .thenAnswer(invocation -> existingWorkspaceIds.contains(invocation.<String>getArgument(0)));
        when(projectToolchainService.requireReadyWorkspaceToolchain(SHARED_PROJECT_ID)).thenReturn(
                new WorkspaceToolchainLayout(rootDirectory.resolve("toolchain-store/linux-arm64"), List.of(), false));
        when(workspaceContainerRepository.findByCompanyIdAndWorkspaceId(any(), anyString()))
                .thenAnswer(invocation -> Optional.ofNullable(savedWorkspaceContainers.get(invocation.<String>getArgument(1))));
        when(workspaceContainerRepository.save(any(WorkspaceContainer.class))).thenAnswer(invocation -> {
            WorkspaceContainer workspaceContainer = invocation.getArgument(0);
            savedWorkspaceContainers.put(workspaceContainer.getWorkspaceId(), workspaceContainer);
            return workspaceContainer;
        });

        WorkspaceContainerSpecFactoryImpl workspaceContainerSpecFactory =
                new WorkspaceContainerSpecFactoryImpl(workspaceRuntimeProperties, TestCompanies.runtimeFolders(workspaceRuntimeProperties));
        PackageProxyProperties packageProxyProperties = new PackageProxyProperties(true, "securedev-package-gateway:1",
                "securedev-npm-proxy:1", rootDirectory.resolve("package-store").toString(), 1.0, 268_435_456L, 1.0,
                1_073_741_824L, 256, 50, 300, 128, "20g", "20g", Duration.ofDays(30), Duration.ofSeconds(30));
        AuditService auditService = mock(AuditService.class);
        packageProxyService = new PackageProxyServiceImpl(packageProxyProperties, fakeWorkspaceContainerRuntime,
                workspaceContainerSpecFactory, auditService);
        assertTrue(packageProxyService.ensurePackageProxiesRunning());
        workspaceContainerService = new WorkspaceContainerServiceImpl(workspaceService, projectToolchainService,
                workspaceContainerRepository, workspaceContainerSpecFactory, fakeWorkspaceContainerRuntime, auditService,
                new WorkspacePackageNetworkServiceImpl(packageProxyProperties, packageProxyService,
                        fakeWorkspaceContainerRuntime, TestCompanies.fixedContext(companyId)),
                new WorkspaceCacheStoreImpl(TestCompanies.runtimeFolders(workspaceRuntimeProperties)),
                mock(com.securedev.backend.projectservices.WorkspaceServicesRunner.class),
                mock(com.securedev.backend.projectservices.WorkspaceSetupRunner.class),
                mock(org.springframework.transaction.PlatformTransactionManager.class), event -> { },
                new PassThroughWorkTreeGuard(), TestCompanies.fixedContext(companyId));
    }

    @Test
    void eachWorkspaceGetsItsOwnInternalNetworkSharedOnlyWithTheGateway() {
        String containerA = workspaceContainerService.ensureWorkspaceContainerRunning(OWNER_ID, WORKSPACE_A).containerId();
        String containerB = workspaceContainerService.ensureWorkspaceContainerRunning(MEMBER_ID, WORKSPACE_B).containerId();

        String networkA = "securedev-" + WORKSPACE_A;
        String networkB = "securedev-" + WORKSPACE_B;
        ManagedNetworkSummary networkSummaryA = networkNamed(networkA).orElseThrow();
        assertTrue(networkSummaryA.internal(), "no route to the internet or the host");
        assertEquals(PackageNetworkNames.WORKSPACE_NETWORK_ROLE, networkSummaryA.role());
        assertEquals(WORKSPACE_A, networkSummaryA.workspaceId());

        String gatewayId = packageProxyService.findPackageGatewayContainerId().orElseThrow();
        // The fake connects a container only through connectContainerToNetwork; the workspace container's own
        // network comes from its spec (networkMode), checked below.
        assertEquals(Set.of(gatewayId), fakeWorkspaceContainerRuntime.connectedContainerIds(networkA));
        assertEquals(Set.of(gatewayId), fakeWorkspaceContainerRuntime.connectedContainerIds(networkB));
        assertEquals(Set.of("packages"), fakeWorkspaceContainerRuntime.aliasesOf(gatewayId, networkA));
        assertEquals(networkA, specOf(WORKSPACE_A).networkMode());
        assertEquals(networkB, specOf(WORKSPACE_B).networkMode());
        for (String sharedNetwork : List.of(PackageNetworkNames.EGRESS_NETWORK, PackageNetworkNames.PACKAGES_BACKEND_NETWORK,
                networkB)) {
            assertFalse(fakeWorkspaceContainerRuntime.connectedContainerIds(sharedNetwork).contains(containerA));
        }
        assertFalse(fakeWorkspaceContainerRuntime.connectedContainerIds(networkA).contains(containerB));
    }

    @Test
    void packageManagersAreSetToTheGatewayAndCargoGetsASourceReplacement() throws IOException {
        workspaceContainerService.ensureWorkspaceContainerRunning(MEMBER_ID, WORKSPACE_B);

        List<String> environment = specOf(WORKSPACE_B).environment();
        for (String expected : List.of("npm_config_registry=http://packages/npm/", "npm_config_audit=false",
                "npm_config_fund=false", "npm_config_update_notifier=false", "yarn_registry=http://packages/npm/",
                "YARN_NPM_REGISTRY_SERVER=http://packages/npm/", "YARN_UNSAFE_HTTP_WHITELIST=packages",
                "COREPACK_NPM_REGISTRY=http://packages/npm/", "npm_config_store_dir=/home/dev/.cache/pnpm-store",
                "CARGO_HOME=/home/dev/.cache/cargo")) {
            assertTrue(environment.contains(expected), expected);
        }
        String cargoConfig = Files.readString(cacheRoot.resolve(WORKSPACE_B).resolve("cargo/config.toml"));
        assertTrue(cargoConfig.contains("replace-with = \"securedev-packages\""), cargoConfig);
        assertTrue(cargoConfig.contains("registry = \"sparse+http://packages/crates/index/\""), cargoConfig);
    }

    @Test
    void theNetworkGoesWithTheWorkspaceAndTheReaperRemovesOnlyOrphanWorkspaceNetworks() {
        workspaceContainerService.ensureWorkspaceContainerRunning(OWNER_ID, WORKSPACE_A);
        workspaceContainerService.ensureWorkspaceContainerRunning(MEMBER_ID, WORKSPACE_B);

        workspaceContainerService.removeWorkspaceContainer(WORKSPACE_A, "removed (workspace deleted)");
        assertTrue(networkNamed("securedev-" + WORKSPACE_A).isEmpty(), "removed with the workspace");
        assertTrue(networkNamed("securedev-" + WORKSPACE_B).isPresent());

        // A network left behind by a crash, for a workspace that no longer exists.
        fakeWorkspaceContainerRuntime.createNetwork("securedev-ws-gone1234", true, Map.of(
                WorkspaceContainerLabels.ROLE, PackageNetworkNames.WORKSPACE_NETWORK_ROLE,
                WorkspaceContainerLabels.WORKSPACE_ID, "ws-gone1234"));
        assertEquals(1, workspaceContainerService.removeOrphanedWorkspaceNetworks());
        assertTrue(networkNamed("securedev-ws-gone1234").isEmpty());
        assertTrue(networkNamed("securedev-" + WORKSPACE_B).isPresent(), "a live workspace keeps its network");
        assertTrue(networkNamed(PackageNetworkNames.EGRESS_NETWORK).isPresent(), "never another role");
        assertTrue(networkNamed(PackageNetworkNames.PACKAGES_BACKEND_NETWORK).isPresent());
    }

    @Test
    void aLinkPlantedInTheCacheIsReplacedNeverFollowed() throws IOException {
        workspaceContainerService.ensureWorkspaceContainerRunning(MEMBER_ID, WORKSPACE_B);
        workspaceContainerService.stopWorkspaceContainer(WORKSPACE_B, "stopped after idle timeout");
        Path outsideFolder = Files.createDirectories(temporaryDirectory.resolve("outside"));
        Path outsideFile = Files.writeString(outsideFolder.resolve("config.toml"), "outside\n");
        Path cargoHome = cacheRoot.resolve(WORKSPACE_B).resolve("cargo");
        Files.delete(cargoHome.resolve("config.toml"));
        Files.createSymbolicLink(cargoHome.resolve("config.toml"), outsideFile);

        workspaceContainerService.ensureWorkspaceContainerRunning(MEMBER_ID, WORKSPACE_B);

        assertEquals("outside\n", Files.readString(outsideFile), "the link target is untouched");
        assertFalse(Files.isSymbolicLink(cargoHome.resolve("config.toml")));
        assertTrue(Files.readString(cargoHome.resolve("config.toml")).contains("packages"));

        // The whole cargo folder replaced by a link: removed and re-created as a real folder.
        workspaceContainerService.stopWorkspaceContainer(WORKSPACE_B, "stopped after idle timeout");
        org.springframework.util.FileSystemUtils.deleteRecursively(cargoHome);
        Files.createSymbolicLink(cargoHome, outsideFolder);
        workspaceContainerService.ensureWorkspaceContainerRunning(MEMBER_ID, WORKSPACE_B);
        assertEquals("outside\n", Files.readString(outsideFile));
        assertFalse(Files.isSymbolicLink(cargoHome));
        assertTrue(Files.readString(cargoHome.resolve("config.toml")).contains("packages"));
    }

    private Optional<ManagedNetworkSummary> networkNamed(String networkName) {
        return fakeWorkspaceContainerRuntime.findManagedNetworks().stream()
                .filter(network -> network.networkName().equals(networkName))
                .findFirst();
    }

    private WorkspaceContainerSpec specOf(String workspaceId) {
        return fakeWorkspaceContainerRuntime.createdSpecs().stream()
                .filter(spec -> workspaceId.equals(spec.workspaceId()))
                .reduce((first, second) -> second)
                .orElseThrow();
    }
}
