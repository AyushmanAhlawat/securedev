package com.securedev.backend.packages;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.runtime.InfrastructureContainerSpec;
import com.securedev.backend.runtime.ManagedNetworkSummary;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.workspace.Workspace;
import com.securedev.backend.workspace.WorkspaceRepository;
import com.securedev.backend.workspace.WorkspaceStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature I2 (P.11, P.12): the gateway access log becomes per-workspace download counts (source address →
 * workspace network → workspace), visible to the project owner only; rows expire after 30 days.
 * In-memory Docker; NOT @Transactional (real per-request transactions).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PackageRequestLogApiTest.FakeDockerConfiguration.class)
class PackageRequestLogApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(999_400L);
    private static final Path STORAGE_ROOT = createStorageRoot();

    @TestConfiguration
    static class FakeDockerConfiguration {
        @Bean
        @Primary
        FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime() {
            return new FakeWorkspaceContainerRuntime();
        }
    }

    @DynamicPropertySource
    static void packageStorage(DynamicPropertyRegistry dynamicPropertyRegistry) {
        dynamicPropertyRegistry.add("securedev.packages.storage-root-directory", STORAGE_ROOT::toString);
    }

    private static Path createStorageRoot() {
        try {
            return Files.createTempDirectory("securedev-package-requests-test").toRealPath();
        } catch (IOException ioException) {
            throw new IllegalStateException(ioException);
        }
    }

    @AfterAll
    static void deleteStorageRoot() throws IOException {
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
    private PackageRequestLogImporter packageRequestLogImporter;

    @Autowired
    private WorkspacePackageRequestRepository workspacePackageRequestRepository;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private UserAccount ownerUserAccount;
    private UserAccount memberUserAccount;
    private UserAccount strangerUserAccount;
    private Long sharedProjectId;
    private String ownerWorkspaceId;
    private String memberWorkspaceId;
    private Path logsDirectory;

    @BeforeEach
    void projectWithTwoWorkspaceNetworks() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = registerOwner("pr-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("pr-member-" + uniqueSuffix);
        strangerUserAccount = registerUser("pr-stranger-" + uniqueSuffix);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString())).thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");

        signInAs(ownerUserAccount);
        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"pr-org\",\"githubRepoName\":\"pr-repo-" + uniqueSuffix + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubLogin\":\"" + memberUserAccount.getGithubLogin() + "\",\"sharedFolderPath\":\"frontend\"}"))
                .andExpect(status().isCreated());
        ownerWorkspaceId = createWorkspace("ws-pro" + uniqueSuffix, ownerUserAccount);
        memberWorkspaceId = createWorkspace("ws-prm" + uniqueSuffix, memberUserAccount);
        logsDirectory = Files.createDirectories(STORAGE_ROOT.resolve("gateway/logs"));
    }

    @Test
    void downloadsAreCountedPerWorkspaceByTheirNetworkAndOnlyDownloadsCount() throws Exception {
        String memberAddress = addressIn(memberWorkspaceId);
        String ownerAddress = addressIn(ownerWorkspaceId);
        String gatewayId = startFakeGateway();
        writeAccessLog(List.of(
                line("2026-12-21T08:00:00+00:00", memberAddress, "GET", "/npm/express/-/express-4.21.2.tgz", 200),
                line("2026-12-21T08:05:00+00:00", memberAddress, "GET", "/npm/express/-/express-4.21.2.tgz", 304),
                line("2026-12-21T08:01:00+00:00", memberAddress, "GET", "/npm/@types/node/-/node-22.1.0.tgz", 200),
                line("2026-12-21T08:02:00+00:00", memberAddress, "GET", "/crates/dl/itoa/1.0.11/download", 200),
                line("2026-12-21T08:03:00+00:00", ownerAddress, "GET", "/npm/is-number/-/is-number-7.0.0.tgz", 200),
                // Not counted: metadata, writes, failures, a mismatched tarball name, an unknown source, garbage.
                line("2026-12-21T08:00:00+00:00", memberAddress, "GET", "/npm/express", 200),
                line("2026-12-21T08:00:00+00:00", memberAddress, "PUT", "/npm/pub", 405),
                line("2026-12-21T08:00:00+00:00", memberAddress, "GET", "/npm/left-pad/-/left-pad-9.9.9.tgz", 404),
                line("2026-12-21T08:00:00+00:00", memberAddress, "GET", "/npm/express/-/evil-1.0.0.tgz", 200),
                line("2026-12-21T08:00:00+00:00", "10.99.0.7", "GET", "/npm/lodash/-/lodash-4.17.21.tgz", 200),
                "not json at all",
                "{\"time\":\"yesterday\",\"source\":\"" + memberAddress + "\"}"));

        assertEquals(5, packageRequestLogImporter.importGatewayAccessLog());

        assertFalse(Files.exists(logsDirectory.resolve("access.log.importing")), "the rotated log is deleted");
        assertTrue(((FakeWorkspaceContainerRuntime) workspaceContainerRuntime).reopenedLogContainerIds().contains(gatewayId),
                "nginx was told to reopen its log");
        WorkspacePackageRequest express = rowOf(memberWorkspaceId, PackageEcosystem.NPM, "express", "4.21.2");
        assertEquals(2, express.getRequestCount());
        assertEquals(Instant.parse("2026-12-21T08:00:00Z"), express.getFirstSeenAt());
        assertEquals(Instant.parse("2026-12-21T08:05:00Z"), express.getLastSeenAt());
        assertEquals(memberUserAccount.getUserAccountId(), express.getUserAccountId());
        assertEquals(sharedProjectId, express.getSharedProjectId());
        assertEquals(1, rowOf(memberWorkspaceId, PackageEcosystem.NPM, "@types/node", "22.1.0").getRequestCount());
        assertEquals(1, rowOf(memberWorkspaceId, PackageEcosystem.CRATES, "itoa", "1.0.11").getRequestCount());
        assertEquals(1, rowOf(ownerWorkspaceId, PackageEcosystem.NPM, "is-number", "7.0.0").getRequestCount());
        assertEquals(4, workspacePackageRequestRepository.findByCompanyIdAndSharedProjectIdOrderByLastSeenAtDesc(companyId, sharedProjectId,
                org.springframework.data.domain.PageRequest.of(0, 50)).size(), "nothing else was recorded");

        // The next minute's log adds to the same row.
        writeAccessLog(List.of(line("2026-12-21T09:00:00+00:00", memberAddress, "GET", "/npm/express/-/express-4.21.2.tgz", 200)));
        assertEquals(1, packageRequestLogImporter.importGatewayAccessLog());
        express = rowOf(memberWorkspaceId, PackageEcosystem.NPM, "express", "4.21.2");
        assertEquals(3, express.getRequestCount());
        assertEquals(Instant.parse("2026-12-21T09:00:00Z"), express.getLastSeenAt());
        assertEquals(0, packageRequestLogImporter.importGatewayAccessLog(), "nothing new");
    }

    @Test
    void onlyTheOwnerSeesThePackageRequestsAndNeverAnAddress() throws Exception {
        String memberAddress = addressIn(memberWorkspaceId);
        writeAccessLog(List.of(line("2026-12-21T08:00:00+00:00", memberAddress, "GET",
                "/npm/express/-/express-4.21.2.tgz", 200)));
        packageRequestLogImporter.importGatewayAccessLog();

        signInAs(ownerUserAccount);
        String ownerView = mockMvc.perform(get("/api/v1/projects/{id}/package-requests", sharedProjectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].workspaceId").value(memberWorkspaceId))
                .andExpect(jsonPath("$[0].githubLogin").value(memberUserAccount.getGithubLogin()))
                .andExpect(jsonPath("$[0].ecosystem").value("NPM"))
                .andExpect(jsonPath("$[0].packageName").value("express"))
                .andExpect(jsonPath("$[0].packageVersion").value("4.21.2"))
                .andExpect(jsonPath("$[0].requestCount").value(1))
                .andReturn().getResponse().getContentAsString();
        assertFalse(ownerView.contains(memberAddress), "no source addresses");

        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/projects/{id}/package-requests", sharedProjectId))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Your role does not allow seeing package requests"));
        signInAs(strangerUserAccount);
        mockMvc.perform(get("/api/v1/projects/{id}/package-requests", sharedProjectId)).andExpect(status().isNotFound());
    }

    @Test
    void rowsExpireAfter30DaysAndALinkedLogIsNeverRead() throws Exception {
        WorkspacePackageRequest oldRequest = new WorkspacePackageRequest(companyId, memberWorkspaceId, sharedProjectId,
                memberUserAccount.getUserAccountId(), PackageEcosystem.NPM, "old-pkg", "1.0.0");
        oldRequest.recordRequests(1, Instant.now().minus(40, ChronoUnit.DAYS), Instant.now().minus(31, ChronoUnit.DAYS));
        workspacePackageRequestRepository.save(oldRequest);
        WorkspacePackageRequest recentRequest = new WorkspacePackageRequest(companyId, memberWorkspaceId, sharedProjectId,
                memberUserAccount.getUserAccountId(), PackageEcosystem.NPM, "recent-pkg", "1.0.0");
        recentRequest.recordRequests(1, Instant.now().minus(2, ChronoUnit.DAYS), Instant.now().minus(1, ChronoUnit.DAYS));
        workspacePackageRequestRepository.save(recentRequest);

        assertTrue(packageRequestLogImporter.deleteExpiredPackageRequests() >= 1);
        assertTrue(workspacePackageRequestRepository.findByCompanyIdAndWorkspaceIdAndEcosystemAndPackageNameAndPackageVersion(companyId, 
                memberWorkspaceId, PackageEcosystem.NPM, "old-pkg", "1.0.0").isEmpty());
        assertTrue(workspacePackageRequestRepository.findByCompanyIdAndWorkspaceIdAndEcosystemAndPackageNameAndPackageVersion(companyId, 
                memberWorkspaceId, PackageEcosystem.NPM, "recent-pkg", "1.0.0").isPresent());

        // The gateway can write its log folder: an access.log that is a link is never followed.
        Path outsideFile = Files.writeString(STORAGE_ROOT.resolve("outside.txt"),
                line("2026-12-21T08:00:00+00:00", addressIn(memberWorkspaceId), "GET", "/npm/a/-/a-1.0.0.tgz", 200) + "\n");
        Files.deleteIfExists(logsDirectory.resolve("access.log"));
        Files.createSymbolicLink(logsDirectory.resolve("access.log"), outsideFile);
        try {
            assertEquals(0, packageRequestLogImporter.importGatewayAccessLog());
            assertTrue(Files.exists(outsideFile), "the link target is untouched");
            assertTrue(workspacePackageRequestRepository.findByCompanyIdAndWorkspaceIdAndEcosystemAndPackageNameAndPackageVersion(companyId, 
                    memberWorkspaceId, PackageEcosystem.NPM, "a", "1.0.0").isEmpty());
        } finally {
            Files.deleteIfExists(logsDirectory.resolve("access.log"));
        }
    }

    // ---------- helpers ----------

    private String createWorkspace(String workspaceId, UserAccount userAccount) {
        Workspace workspace = new Workspace(workspaceId, sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(),
                userAccount, STORAGE_ROOT.resolve("unused").resolve(workspaceId).toString());
        workspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(workspace);
        workspaceContainerRuntime.createNetwork(PackageNetworkNames.workspaceNetworkOf(workspaceId), true, Map.of(
                WorkspaceContainerLabels.ROLE, PackageNetworkNames.WORKSPACE_NETWORK_ROLE,
                WorkspaceContainerLabels.WORKSPACE_ID, workspaceId,
                WorkspaceContainerLabels.COMPANY, String.valueOf(companyId)));
        return workspaceId;
    }

    /** ".3" inside the workspace network's (fake) /24 subnet. */
    private String addressIn(String workspaceId) {
        ManagedNetworkSummary workspaceNetwork = workspaceContainerRuntime.findManagedNetworks().stream()
                .filter(network -> network.networkName().equals(PackageNetworkNames.workspaceNetworkOf(workspaceId)))
                .findFirst().orElseThrow();
        return workspaceNetwork.subnets().getFirst().replace(".0/24", ".3");
    }

    private String startFakeGateway() {
        workspaceContainerRuntime.createNetwork(PackageNetworkNames.PACKAGES_BACKEND_NETWORK, true, Map.of());
        return workspaceContainerRuntime.startInfrastructureContainer(new InfrastructureContainerSpec(
                "securedev-package-gateway", "securedev-package-gateway:1", PackageNetworkNames.GATEWAY_ROLE, "101",
                List.of(), Map.of(), List.of(), Map.of(), PackageNetworkNames.PACKAGES_BACKEND_NETWORK, List.of(),
                List.of("ALL"), List.of(), Map.of(), 1, 1, 1, 1, List.of()));
    }

    private void writeAccessLog(List<String> lines) throws IOException {
        Files.write(logsDirectory.resolve("access.log"), lines);
    }

    private static String line(String time, String source, String method, String path, int status) {
        return "{\"time\":\"" + time + "\",\"source\":\"" + source + "\",\"method\":\"" + method + "\",\"path\":\""
                + path + "\",\"status\":" + status + "}";
    }

    private WorkspacePackageRequest rowOf(String workspaceId, PackageEcosystem ecosystem, String name, String version) {
        return workspacePackageRequestRepository.findByCompanyIdAndWorkspaceIdAndEcosystemAndPackageNameAndPackageVersion(companyId, 
                workspaceId, ecosystem, name, version).orElseThrow(() -> new AssertionError(name + " not recorded"));
    }

    private UserAccount registerUser(String githubLogin) {
        return testTenants.user(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(), githubLogin, null);
    }

    private UserAccount registerOwner(String githubLogin) {
        return testTenants.owner(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(), githubLogin, null);
    }

    private void signInAs(UserAccount userAccount) {
        when(currentUserProvider.getCurrentUserAccountId()).thenReturn(userAccount.getUserAccountId());
    }
}
