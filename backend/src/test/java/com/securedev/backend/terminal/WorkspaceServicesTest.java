package com.securedev.backend.terminal;

import com.securedev.backend.company.CompanyFolders;
import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.packages.WorkspacePackageNetworkService;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectMemberRole;
import com.securedev.backend.projectservices.ConfirmedProjectServices;
import com.securedev.backend.projectservices.ProjectServicesDefinition;
import com.securedev.backend.projectservices.ProjectServicesProperties;
import com.securedev.backend.projectservices.ProjectServicesService;
import com.securedev.backend.projectservices.WorkspaceServicesRunnerImpl;
import com.securedev.backend.projectservices.dto.WorkspaceServicesStatusResponse;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.runtime.ServiceContainerSpec;
import com.securedev.backend.runtime.ServiceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceCacheStore;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Feature I3 (S.6–S.8, S.10) with an in-memory Docker: confirmed services start with the workspace container, in
 * ITS network namespace, locked down; env values reach the workspace container; a changed definition recreates
 * what changed; services stop, go and lose their data with the workspace.
 */
class WorkspaceServicesTest {

    private final Long companyId = 1L;

    private static final String WORKSPACE_ID = "ws-svc12345";
    private static final Long USER_ID = 7L;
    private static final Long PROJECT_ID = 2L;

    @TempDir
    Path temporaryDirectory;

    private final FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime = new FakeWorkspaceContainerRuntime();
    private final ProjectServicesService projectServicesService = mock(ProjectServicesService.class);
    private final AtomicReference<ConfirmedProjectServices> confirmed = new AtomicReference<>();
    private final Map<String, WorkspaceContainer> savedWorkspaceContainers = new ConcurrentHashMap<>();
    private Path workspaceDirectory;
    private Path serviceDataRoot;
    private WorkspaceServicesRunnerImpl workspaceServicesRunner;
    private WorkspaceContainerService workspaceContainerService;

    @BeforeEach
    void workspaceWithConfirmedServices() throws IOException {
        Path root = temporaryDirectory.toRealPath();
        workspaceDirectory = Files.createDirectories(root.resolve("workspaces").resolve(WORKSPACE_ID));
        Files.createDirectories(workspaceDirectory.resolve("scripts"));
        Files.writeString(workspaceDirectory.resolve("scripts/seed.js"), "db.items.insertOne({a: 1});\n");
        serviceDataRoot = root.resolve("service-data");
        WorkspaceRuntimeProperties workspaceRuntimeProperties = new WorkspaceRuntimeProperties(
                "unix:///var/run/docker.sock", "securedev-base:1", "securedev-base-tauri:1", 1.0, 2_147_483_648L,
                256, Duration.ofMinutes(30), 3, root.resolve("workspaces").toString(), root.resolve("caches").toString(),
                root.resolve("toolchain-store").toString(), List.of(root.resolve("git-stores").toString()));
        ProjectServicesProperties projectServicesProperties = new ProjectServicesProperties(Map.of(
                "mongo:7", new ProjectServicesProperties.ApprovedServiceImage("sha256:" + "a".repeat(64), 27017,
                        "999:999", "/data/db", List.of("/data/configdb", "/tmp"),
                        List.of("mongod", "--bind_ip", "127.0.0.1"), "/docker-entrypoint-initdb.d"),
                "redis:7", new ProjectServicesProperties.ApprovedServiceImage("sha256:" + "b".repeat(64), 6379,
                        "999:999", "/data", List.of("/tmp"), List.of("redis-server", "--bind", "127.0.0.1"), null)),
                4, 50, 20, 10, Duration.ofMinutes(15), 262_144, serviceDataRoot.toString(), 0.5, 536_870_912L, 128,
                false, false);
        when(projectServicesService.findConfirmedProjectServices(PROJECT_ID))
                .thenAnswer(invocation -> Optional.ofNullable(confirmed.get()));
        confirm(1, definition("app"));

        WorkspaceService workspaceService = mock(WorkspaceService.class);
        when(workspaceService.requireWorkspaceAccess(USER_ID, WORKSPACE_ID)).thenReturn(new WorkspaceAccessContext(
                WORKSPACE_ID, workspaceDirectory, new ProjectAccessGrant(PROJECT_ID, USER_ID, ProjectMemberRole.OWNER, null)));
        ProjectToolchainService projectToolchainService = mock(ProjectToolchainService.class);
        when(projectToolchainService.requireReadyWorkspaceToolchain(PROJECT_ID)).thenReturn(new WorkspaceToolchainLayout(
                root.resolve("toolchain-store/linux-arm64"), List.of(), false));
        WorkspaceContainerRepository workspaceContainerRepository = mock(WorkspaceContainerRepository.class);
        when(workspaceContainerRepository.findByCompanyIdAndWorkspaceId(any(), anyString()))
                .thenAnswer(invocation -> Optional.ofNullable(savedWorkspaceContainers.get(invocation.<String>getArgument(0))));
        when(workspaceContainerRepository.save(any(WorkspaceContainer.class))).thenAnswer(invocation -> {
            WorkspaceContainer workspaceContainer = invocation.getArgument(0);
            savedWorkspaceContainers.put(workspaceContainer.getWorkspaceId(), workspaceContainer);
            return workspaceContainer;
        });
        workspaceServicesRunner = new WorkspaceServicesRunnerImpl(projectServicesService, projectServicesProperties,
                new ServiceContainerSpecFactoryImpl(workspaceRuntimeProperties), fakeWorkspaceContainerRuntime, new com.securedev.backend.projectservices.InMemoryWorkspaceServiceFailureStore(),
                TestCompanies.mappedFolders(java.util.Map.of(CompanyFolders.SERVICE_DATA,
                        java.nio.file.Path.of(projectServicesProperties.serviceDataRootDirectory()))), TestCompanies.fixedContext(companyId));
        workspaceContainerService = new WorkspaceContainerServiceImpl(workspaceService, projectToolchainService,
                workspaceContainerRepository, new WorkspaceContainerSpecFactoryImpl(workspaceRuntimeProperties, TestCompanies.runtimeFolders(workspaceRuntimeProperties)),
                fakeWorkspaceContainerRuntime, mock(AuditService.class), mock(WorkspacePackageNetworkService.class),
                mock(WorkspaceCacheStore.class), workspaceServicesRunner,
                mock(com.securedev.backend.projectservices.WorkspaceSetupRunner.class),
                mock(org.springframework.transaction.PlatformTransactionManager.class), event -> { },
                new PassThroughWorkTreeGuard(), TestCompanies.fixedContext(companyId));
    }

    private static ProjectServicesDefinition definition(String databaseName) {
        return new ProjectServicesDefinition(
                List.of(new ProjectServicesDefinition.ProjectServiceEntry("mongo:7", "mongo",
                                Map.of("MONGO_INITDB_DATABASE", databaseName), "scripts/seed.js"),
                        new ProjectServicesDefinition.ProjectServiceEntry("redis:7", "cache", Map.of(), null)),
                Map.of("MONGO_URI", "mongodb://localhost:27017/" + databaseName, "REDIS_URL", "redis://localhost:6379"),
                List.of(), Map.of());
    }

    private void confirm(int version, ProjectServicesDefinition definition) {
        confirmed.set(new ConfirmedProjectServices(PROJECT_ID, version, definition));
    }

    @Test
    void servicesStartWithTheWorkspaceInItsNetworkNamespaceAndLockedDown() {
        String workspaceContainerId = workspaceContainerService.ensureWorkspaceContainerRunning(USER_ID, WORKSPACE_ID).containerId();

        assertEquals(List.of("mongo@sha256:" + "a".repeat(64), "redis@sha256:" + "b".repeat(64)),
                fakeWorkspaceContainerRuntime.pulledImages(), "pulled by digest, server-side");
        Map<String, ServiceContainerSpec> serviceSpecs = specsByAlias();
        assertEquals(List.of("cache", "mongo"), serviceSpecs.keySet().stream().sorted().toList());
        for (ServiceContainerSpec serviceSpec : serviceSpecs.values()) {
            assertEquals("container:" + workspaceContainerId, serviceSpec.networkMode(), "the workspace's localhost");
            assertEquals("999:999", serviceSpec.containerUser(), "never root");
            assertEquals(List.of("ALL"), serviceSpec.droppedCapabilities());
            assertEquals(List.of("no-new-privileges:true"), serviceSpec.securityOptions());
            assertEquals(serviceSpec.memoryBytes(), serviceSpec.memorySwapBytes());
            assertEquals(128, serviceSpec.pidsLimit());
            assertEquals(WORKSPACE_ID, serviceSpec.labels().get(WorkspaceContainerLabels.WORKSPACE_ID));
            assertEquals("workspace-service", serviceSpec.labels().get(WorkspaceContainerLabels.KIND));
            assertTrue(serviceSpec.mounts().getFirst().hostPath().startsWith(realPathOf(serviceDataRoot.resolve(WORKSPACE_ID))));
            assertFalse(serviceSpec.mounts().getFirst().readOnly(), "only the data folder is writable");
            serviceSpec.tmpfsMounts().values().forEach(options -> assertTrue(options.contains("uid=999")));
        }
        ServiceContainerSpec mongoSpec = serviceSpecs.get("mongo");
        assertEquals(List.of("mongod", "--bind_ip", "127.0.0.1"), mongoSpec.command(), "localhost only");
        assertEquals(2, mongoSpec.mounts().size());
        assertTrue(mongoSpec.mounts().get(1).readOnly(), "the seed file is read-only");
        assertEquals("/docker-entrypoint-initdb.d/seed.js", mongoSpec.mounts().get(1).containerPath());
        assertTrue(mongoSpec.environment().contains("MONGO_INITDB_DATABASE=app"));
        assertFalse(mongoSpec.toString().contains("MONGO_INITDB_DATABASE"), "no env values in toString");

        WorkspaceContainerSpec workspaceSpec = workspaceSpec();
        assertTrue(workspaceSpec.environment().contains("MONGO_URI=mongodb://localhost:27017/app"), "env values reach the workspace");
        assertTrue(workspaceSpec.environment().contains("REDIS_URL=redis://localhost:6379"));
        assertFalse(workspaceSpec.toString().contains("MONGO_URI"), "no env values in toString");
    }

    @Test
    void aChangedDefinitionRecreatesWhatChangedAndARemovedServiceGoes() {
        String firstContainerId = workspaceContainerService.ensureWorkspaceContainerRunning(USER_ID, WORKSPACE_ID).containerId();
        String firstMongoId = idOf("mongo");
        String firstCacheId = idOf("cache");
        assertEquals(firstContainerId, workspaceContainerService.ensureWorkspaceContainerRunning(USER_ID, WORKSPACE_ID).containerId());
        assertEquals(firstMongoId, idOf("mongo"), "unchanged: reused");

        // v2 changes mongo's env and the workspace env: both are recreated; the new container means a new network
        // namespace, so redis is recreated too.
        confirm(2, definition("shop"));
        String secondContainerId = workspaceContainerService.ensureWorkspaceContainerRunning(USER_ID, WORKSPACE_ID).containerId();
        assertNotEquals(firstContainerId, secondContainerId);
        assertNotEquals(firstMongoId, idOf("mongo"));
        assertNotEquals(firstCacheId, idOf("cache"));
        assertTrue(workspaceSpec().environment().contains("MONGO_URI=mongodb://localhost:27017/shop"));
        assertEquals("container:" + secondContainerId, specsByAlias().get("cache").networkMode());
        assertTrue(fakeWorkspaceContainerRuntime.findContainer(firstMongoId).isEmpty(), "the old one is removed");

        // v3 drops redis: its container goes.
        confirm(3, new ProjectServicesDefinition(List.of(new ProjectServicesDefinition.ProjectServiceEntry(
                "mongo:7", "mongo", Map.of("MONGO_INITDB_DATABASE", "shop"), "scripts/seed.js")),
                definition("shop").env(), List.of(), Map.of()));
        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ID, WORKSPACE_ID);
        assertEquals(List.of("mongo"), runningAliases());
    }

    @Test
    void servicesStopAndGoWithTheWorkspaceContainerAndTheirDataGoesWithTheWorkspace() throws IOException {
        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ID, WORKSPACE_ID);
        Files.writeString(serviceDataRoot.resolve(WORKSPACE_ID).resolve("mongo").resolve("collection-0.wt"), "data");
        Path outsideFile = Files.writeString(temporaryDirectory.resolve("outside.txt"), "keep me");
        Files.createSymbolicLink(serviceDataRoot.resolve(WORKSPACE_ID).resolve("cache").resolve("link"), outsideFile);

        workspaceContainerService.stopWorkspaceContainer(WORKSPACE_ID, "stopped after idle timeout");
        assertTrue(runningAliases().isEmpty(), "stopped with the workspace container");
        assertEquals(2, fakeWorkspaceContainerRuntime.findWorkspaceServiceContainers(1L, WORKSPACE_ID).size(), "kept");

        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ID, WORKSPACE_ID);
        assertEquals(List.of("cache", "mongo"), runningAliases(), "started again");

        workspaceContainerService.removeWorkspaceContainer(WORKSPACE_ID, "removed (workspace deleted)");
        assertTrue(fakeWorkspaceContainerRuntime.findWorkspaceServiceContainers(1L, WORKSPACE_ID).isEmpty());
        assertTrue(workspaceServicesRunner.deleteWorkspaceServiceData(WORKSPACE_ID));
        assertFalse(Files.exists(serviceDataRoot.resolve(WORKSPACE_ID)), "the dev databases are deleted");
        assertEquals("keep me", Files.readString(outsideFile), "a link is removed, never followed");
        assertFalse(workspaceServicesRunner.deleteWorkspaceServiceData("../etc"), "invalid ids are refused");
    }

    @Test
    void orphanServicesOfADeletedWorkspaceAreRemovedByTheReaper() {
        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ID, WORKSPACE_ID);
        WorkspaceService noWorkspace = mock(WorkspaceService.class);
        when(noWorkspace.existsWorkspace(anyString())).thenReturn(false);
        WorkspaceContainerService reaperView = new WorkspaceContainerServiceImpl(noWorkspace,
                mock(ProjectToolchainService.class), mock(WorkspaceContainerRepository.class),
                mock(com.securedev.backend.runtime.WorkspaceContainerSpecFactory.class), fakeWorkspaceContainerRuntime,
                mock(AuditService.class), mock(WorkspacePackageNetworkService.class), mock(WorkspaceCacheStore.class),
                workspaceServicesRunner, mock(com.securedev.backend.projectservices.WorkspaceSetupRunner.class),
                mock(org.springframework.transaction.PlatformTransactionManager.class), event -> { },
                new PassThroughWorkTreeGuard(), TestCompanies.fixedContext(companyId));

        assertEquals(3, reaperView.removeOrphanedWorkspaceContainers(), "the workspace container + 2 services");
        assertTrue(fakeWorkspaceContainerRuntime.findWorkspaceServiceContainers(1L, WORKSPACE_ID).isEmpty());
    }

    /** The member sees WHY a service is missing: fixed reasons only, the other services still run. */
    @Test
    void aServiceThatFailsToStartIsReportedWithASafeReasonAndTheOthersStillRun() {
        assertEquals(List.of("NOT_STARTED", "NOT_STARTED"), states(), "before the first open");

        fakeWorkspaceContainerRuntime.failStartsOfService("cache");
        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ID, WORKSPACE_ID);

        WorkspaceServicesStatusResponse status = workspaceServicesRunner.servicesStatus(WORKSPACE_ID, PROJECT_ID);
        assertEquals(1, status.definitionVersion());
        assertEquals("RUNNING", stateOf(status, "mongo").state());
        assertEquals("FAILED", stateOf(status, "cache").state());
        assertEquals("it could not be started; it is tried again with the next terminal", stateOf(status, "cache").reason());
        assertEquals(6379, stateOf(status, "cache").port());
        String statusText = status.toString();
        assertFalse(statusText.contains(temporaryDirectory.toString()), "no paths");
        assertFalse(statusText.contains("mongodb://"), "no env values");
        assertFalse(statusText.contains("Docker"), "no Docker messages");
    }

    @Test
    void anUndownloadableImageACrashAndAStopAreReportedAndAFixedServiceRunsAgain() {
        fakeWorkspaceContainerRuntime.failPullsOf("redis@");
        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ID, WORKSPACE_ID);
        assertEquals("its image could not be downloaded; it is tried again with the next terminal",
                stateOf(workspaceServicesRunner.servicesStatus(WORKSPACE_ID, PROJECT_ID), "cache").reason());

        fakeWorkspaceContainerRuntime.crashServiceContainer(idOf("mongo"), 1);
        WorkspaceServicesStatusResponse.ServiceStatusResponse crashed =
                stateOf(workspaceServicesRunner.servicesStatus(WORKSPACE_ID, PROJECT_ID), "mongo");
        assertEquals("FAILED", crashed.state());
        assertEquals("stopped unexpectedly (exit code 1)", crashed.reason());

        // The registry is back: the next terminal open starts the missing one and restarts the crashed one.
        fakeWorkspaceContainerRuntime.allowAllPulls();
        workspaceContainerService.ensureWorkspaceContainerRunning(USER_ID, WORKSPACE_ID);
        assertEquals(List.of("RUNNING", "RUNNING"), states());

        workspaceContainerService.stopWorkspaceContainer(WORKSPACE_ID, "stopped after idle timeout");
        assertEquals(List.of("STOPPED", "STOPPED"), states(), "stopped with the workspace is not a failure");
    }

    private List<String> states() {
        WorkspaceServicesStatusResponse status = workspaceServicesRunner.servicesStatus(WORKSPACE_ID, PROJECT_ID);
        return status.services().stream().sorted(java.util.Comparator.comparing(service -> service.alias()))
                .map(service -> service.state()).toList();
    }

    private static WorkspaceServicesStatusResponse.ServiceStatusResponse stateOf(WorkspaceServicesStatusResponse status,
                                                                                 String alias) {
        return status.services().stream().filter(service -> alias.equals(service.alias())).findFirst().orElseThrow();
    }

    private Map<String, ServiceContainerSpec> specsByAlias() {
        Map<String, ServiceContainerSpec> specs = new java.util.HashMap<>();
        fakeWorkspaceContainerRuntime.findWorkspaceServiceContainers(1L, WORKSPACE_ID).forEach(summary ->
                specs.put(summary.alias(), fakeWorkspaceContainerRuntime.serviceSpecsById().get(summary.containerId())));
        return specs;
    }

    private String idOf(String alias) {
        return fakeWorkspaceContainerRuntime.findWorkspaceServiceContainers(1L, WORKSPACE_ID).stream()
                .filter(summary -> alias.equals(summary.alias())).findFirst().orElseThrow().containerId();
    }

    private List<String> runningAliases() {
        return fakeWorkspaceContainerRuntime.findWorkspaceServiceContainers(1L, WORKSPACE_ID).stream()
                .filter(summary -> summary.running()).map(summary -> summary.alias()).sorted().toList();
    }

    private WorkspaceContainerSpec workspaceSpec() {
        List<WorkspaceContainerSpec> createdSpecs = fakeWorkspaceContainerRuntime.createdSpecs();
        return createdSpecs.get(createdSpecs.size() - 1);
    }

    private static Path realPathOf(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException ioException) {
            throw new IllegalStateException(ioException);
        }
    }
}
