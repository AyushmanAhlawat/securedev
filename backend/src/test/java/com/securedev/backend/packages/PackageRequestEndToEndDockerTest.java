package com.securedev.backend.packages;

import org.junit.jupiter.api.BeforeEach;
import com.securedev.backend.company.TestTenants;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.core.command.WaitContainerResultCallback;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.runtime.ContainerHealth;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.InfrastructureContainerRequest;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactory;
import com.securedev.backend.runtime.WorkspaceContainerSummary;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.workspace.Workspace;
import com.securedev.backend.workspace.WorkspaceRepository;
import com.securedev.backend.workspace.WorkspaceStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.FileSystemUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * I2-B2 end to end against REAL Docker and the real gateway image: a real npm tarball and a real crate are
 * downloaded through the gateway from inside a workspace network, and the real importer turns the gateway's
 * access log into rows in workspace_package_requests (and the owner sees them). The Spring context uses the real
 * Docker runtime with its own random instance id; the proxies use "itest" names.
 * Tagged "network": needs npm and crates.io through the package gateway, so it may fail when the internet is
 * slow; the gate runs and reports it apart.
 */
@Tag("network")
@SpringBootTest
@AutoConfigureMockMvc
@EnabledIf("com.securedev.backend.packages.PackageRequestEndToEndDockerTest#dockerWithPackageImagesAvailable")
class PackageRequestEndToEndDockerTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    @BeforeEach
    void inAFreshCompany() {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
    }

    private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 6);
    private static final Path STORAGE_ROOT = createStorageRoot();
    private static final String EGRESS_NETWORK = "securedev-itest-egress-" + RUN_ID;
    private static final String BACKEND_NETWORK = "securedev-itest-backend-" + RUN_ID;
    private static final String GATEWAY_ROLE = "itest-gateway-" + RUN_ID;
    private static final String NPM_PROXY_ROLE = "itest-npm-" + RUN_ID;
    private static final List<String> createdNetworkNames = new ArrayList<>();
    private static WorkspaceContainerRuntime runtimeForCleanup;

    @DynamicPropertySource
    static void packageStorage(DynamicPropertyRegistry dynamicPropertyRegistry) {
        dynamicPropertyRegistry.add("securedev.packages.storage-root-directory", STORAGE_ROOT::toString);
    }

    static boolean dockerWithPackageImagesAvailable() {
        try (DockerClient availabilityClient = DockerTestSupport.createDockerClient()) {
            for (String imageName : List.of("securedev-package-gateway:1", "securedev-npm-proxy:1", "securedev-installer:1")) {
                availabilityClient.inspectImageCmd(imageName).exec();
            }
            return true;
        } catch (Exception dockerOrImageUnavailable) {
            return false;
        }
    }

    private static Path createStorageRoot() {
        try {
            return Files.createTempDirectory("securedev-itest-request-log-" + RUN_ID).toRealPath();
        } catch (IOException ioException) {
            throw new IllegalStateException(ioException);
        }
    }

    @AfterAll
    static void removeEverything() throws IOException {
        if (runtimeForCleanup != null) {
            for (String role : List.of(GATEWAY_ROLE, NPM_PROXY_ROLE)) {
                for (WorkspaceContainerSummary serviceContainer : runtimeForCleanup.findInfrastructureContainers(role)) {
                    runtimeForCleanup.removeContainer(serviceContainer.containerId());
                }
            }
            createdNetworkNames.forEach(runtimeForCleanup::removeNetwork);
        }
        FileSystemUtils.deleteRecursively(STORAGE_ROOT);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private SharedProjectRepository sharedProjectRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceContainerRuntime workspaceContainerRuntime;

    @Autowired
    private WorkspaceContainerSpecFactory workspaceContainerSpecFactory;

    @Autowired
    private PackageRequestLogImporter packageRequestLogImporter;

    @Autowired
    private WorkspacePackageRequestRepository workspacePackageRequestRepository;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    @Test
    void realNpmAndCrateDownloadsThroughTheGatewayBecomeRowsTheOwnerSees() throws Exception {
        runtimeForCleanup = workspaceContainerRuntime;
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        UserAccount ownerUserAccount = testTenants.owner(companyId, 
                999_300L + Math.abs(uniqueSuffix.hashCode() % 1000), "e2e-owner-" + uniqueSuffix, null);
        when(currentUserProvider.getCurrentUserAccountId()).thenReturn(ownerUserAccount.getUserAccountId());
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString())).thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"e2e-org\",\"githubRepoName\":\"e2e-repo-" + uniqueSuffix + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        Long sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        String workspaceId = "ws-e2e" + uniqueSuffix;
        Workspace workspace = new Workspace(workspaceId, sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(),
                ownerUserAccount, STORAGE_ROOT.resolve("unused").toString());
        workspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(workspace);

        String workspaceNetwork = startGatewayWithAWorkspaceNetwork(workspaceId);
        String downloads = runCurlClient(workspaceNetwork, """
                printf 'NPM %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' http://packages/npm/is-number/-/is-number-7.0.0.tgz)"
                printf 'CRATE %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' http://packages/crates/dl/itoa/1.0.11/download)"
                printf 'METADATA %s\\n' "$(curl -s -o /dev/null -w '%{http_code}' http://packages/npm/is-number)"
                """);
        assertTrue(downloads.contains("NPM 200"), downloads);
        assertTrue(downloads.contains("CRATE 200"), downloads);

        String accessLog = Files.readString(STORAGE_ROOT.resolve("gateway/logs/access.log"));
        assertTrue(accessLog.contains("\"path\":\"/npm/is-number/-/is-number-7.0.0.tgz\""),
                "the ORIGINAL path is logged, not the internal rewrite: " + accessLog);
        assertTrue(accessLog.contains("\"path\":\"/crates/dl/itoa/1.0.11/download\""), accessLog);

        assertTrue(packageRequestLogImporter.importGatewayAccessLog() >= 2);

        assertEquals(1, workspacePackageRequestRepository.findByCompanyIdAndWorkspaceIdAndEcosystemAndPackageNameAndPackageVersion(companyId, 
                workspaceId, PackageEcosystem.NPM, "is-number", "7.0.0").orElseThrow().getRequestCount());
        assertEquals(1, workspacePackageRequestRepository.findByCompanyIdAndWorkspaceIdAndEcosystemAndPackageNameAndPackageVersion(companyId, 
                workspaceId, PackageEcosystem.CRATES, "itoa", "1.0.11").orElseThrow().getRequestCount());
        String ownerView = mockMvc.perform(get("/api/v1/projects/{id}/package-requests", sharedProjectId))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> listedPackages = JsonPath.read(ownerView, "$[*].packageName");
        List<String> listedEcosystems = JsonPath.read(ownerView, "$[*].ecosystem");
        assertTrue(listedPackages.containsAll(List.of("is-number", "itoa")), ownerView);
        assertTrue(listedEcosystems.containsAll(List.of("NPM", "CRATES")), ownerView);
    }

    /** Verdaccio + gateway (storage = the importer's folder) and the workspace's own network with the gateway. */
    private String startGatewayWithAWorkspaceNetwork(String workspaceId) throws IOException {
        Map<String, String> itestLabels = Map.of(WorkspaceContainerLabels.ROLE, "itest");
        workspaceContainerRuntime.createNetwork(EGRESS_NETWORK, false, itestLabels);
        createdNetworkNames.add(EGRESS_NETWORK);
        workspaceContainerRuntime.createNetwork(BACKEND_NETWORK, true, itestLabels);
        createdNetworkNames.add(BACKEND_NETWORK);
        Path npmStorage = Files.createDirectories(STORAGE_ROOT.resolve("npm"));
        String npmProxyContainerId = workspaceContainerRuntime.startInfrastructureContainer(
                workspaceContainerSpecFactory.createInfrastructureContainerSpec(new InfrastructureContainerRequest(
                        NPM_PROXY_ROLE, "securedev-npm-proxy:1", "10001", List.of(), STORAGE_ROOT, npmStorage,
                        "/verdaccio/storage", BACKEND_NETWORK, List.of("verdaccio"), 1.0, 1_073_741_824L, 256, Map.of())));
        workspaceContainerRuntime.connectContainerToNetwork(npmProxyContainerId, EGRESS_NETWORK, List.of());
        Path gatewayStorage = Files.createDirectories(STORAGE_ROOT.resolve("gateway"));
        Files.createDirectories(gatewayStorage.resolve("logs"));
        Files.createDirectories(gatewayStorage.resolve("crates"));
        Files.createDirectories(gatewayStorage.resolve("maven"));
        String gatewayContainerId = workspaceContainerRuntime.startInfrastructureContainer(
                workspaceContainerSpecFactory.createInfrastructureContainerSpec(new InfrastructureContainerRequest(
                        GATEWAY_ROLE, "securedev-package-gateway:1", "101", List.of(), STORAGE_ROOT, gatewayStorage,
                        "/var/cache/securedev-gateway", BACKEND_NETWORK, List.of(), 1.0, 268_435_456L, 256,
                        Map.of("net.ipv4.ip_unprivileged_port_start", "0"))));
        workspaceContainerRuntime.connectContainerToNetwork(gatewayContainerId, EGRESS_NETWORK, List.of());

        // Labelled like a real workspace network: the importer maps sources by these labels and its subnet.
        String workspaceNetwork = PackageNetworkNames.workspaceNetworkOf(workspaceId);
        workspaceContainerRuntime.createNetwork(workspaceNetwork, true, Map.of(
                WorkspaceContainerLabels.ROLE, PackageNetworkNames.WORKSPACE_NETWORK_ROLE,
                WorkspaceContainerLabels.WORKSPACE_ID, workspaceId,
                WorkspaceContainerLabels.COMPANY, String.valueOf(companyId)));
        createdNetworkNames.add(workspaceNetwork);
        workspaceContainerRuntime.connectContainerToNetwork(gatewayContainerId, workspaceNetwork,
                List.of(PackageNetworkNames.GATEWAY_ALIAS));
        awaitHealthy(npmProxyContainerId);
        awaitHealthy(gatewayContainerId);
        return workspaceNetwork;
    }

    /** A throwaway curl container in the workspace network (no workspace label: never seen as an orphan). */
    private static String runCurlClient(String networkName, String shellScript) {
        try (DockerClient dockerClient = DockerTestSupport.createDockerClient()) {
            String clientId = dockerClient.createContainerCmd("securedev-installer:1")
                    .withName("securedev-itest-client-" + UUID.randomUUID().toString().substring(0, 8))
                    .withUser("1000:1000").withEntrypoint("sh", "-c").withCmd(shellScript)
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
                        .exec(new ResultCallback.Adapter<Frame>() {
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
            } finally {
                dockerClient.removeContainerCmd(clientId).withForce(true).exec();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        } catch (IOException closeFailure) {
            throw new IllegalStateException(closeFailure);
        }
    }

    private void awaitHealthy(String containerId) {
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
