package com.securedev.backend.terminal;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectAppAccessService;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.workspace.Workspace;
import com.securedev.backend.workspace.WorkspaceDeletionService;
import com.securedev.backend.workspace.WorkspaceRepository;
import com.securedev.backend.workspace.WorkspaceStatus;
import com.securedev.backend.workspace.WorkspaceStorageLocator;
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
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature I (I3-B1, I3-B2) with REAL transactions: the cleanup that runs after a workspace deletion or a
 * project disable commits really removes the container row (it used to join the finished transaction and be
 * lost), the container, and (on deletion) the sensitive private cache. NOT @Transactional on purpose.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TerminalCleanupTransactionTest.FakeDockerConfiguration.class)
class TerminalCleanupTransactionTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;
    @Autowired
    private com.securedev.backend.company.CompanyFolders companyFolders;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(998_000L);
    private static final Path TEST_ROOT_DIRECTORY = createTestRootDirectory();

    @TestConfiguration
    static class FakeDockerConfiguration {
        @Bean
        @Primary
        FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime() {
            return new FakeWorkspaceContainerRuntime();
        }
    }

    @DynamicPropertySource
    static void storageRoots(DynamicPropertyRegistry dynamicPropertyRegistry) {
        dynamicPropertyRegistry.add("securedev.git.workspace-root-directory",
                () -> TEST_ROOT_DIRECTORY.resolve("workspaces").toString());
        dynamicPropertyRegistry.add("securedev.git.workspace-store-root-directory",
                () -> TEST_ROOT_DIRECTORY.resolve("git-workspace-stores").toString());
        dynamicPropertyRegistry.add("securedev.runtime.workspace-cache-root-directory",
                () -> TEST_ROOT_DIRECTORY.resolve("workspace-caches").toString());
        dynamicPropertyRegistry.add("securedev.storage.data-root-directory",
                () -> TEST_ROOT_DIRECTORY.resolve("data").toString());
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
    private WorkspaceStorageLocator workspaceStorageLocator;

    @Autowired
    private WorkspaceContainerRepository workspaceContainerRepository;

    @Autowired
    private WorkspaceDeletionService workspaceDeletionService;

    @Autowired
    private SharedProjectAppAccessService sharedProjectAppAccessService;

    @Autowired
    private WorkspaceContainerRuntime workspaceContainerRuntime;

    @Autowired
    private AuditService auditService;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private UserAccount ownerUserAccount;
    private Long sharedProjectId;
    private String githubRepoFullName;
    private String workspaceId;

    private static Path createTestRootDirectory() {
        try {
            return Files.createTempDirectory("securedev-cleanup-transaction-test").toRealPath();
        } catch (IOException ioException) {
            throw new IllegalStateException(ioException);
        }
    }

    @AfterAll
    static void deleteTestRootDirectory() throws IOException {
        FileSystemUtils.deleteRecursively(TEST_ROOT_DIRECTORY);
    }

    @BeforeEach
    void projectWithAWorkspaceThatHasAContainerAndACache() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = testTenants.owner(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(),
                "ct-owner-" + uniqueSuffix, null);
        when(currentUserProvider.getCurrentUserAccountId()).thenReturn(ownerUserAccount.getUserAccountId());
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(77L));
        testTenants.linkGithubInstallation(companyId, 77L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString()))
                .thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"ct-org\",\"githubRepoName\":\"ct-repo-" + uniqueSuffix + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        githubRepoFullName = "ct-org/ct-repo-" + uniqueSuffix;

        workspaceId = "ws-ct" + uniqueSuffix;
        Path workTreePath = Files.createDirectories(workspaceStorageLocator.workTreePathOf(workspaceId));
        Workspace workspace = new Workspace(workspaceId, sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(),
                ownerUserAccount, workTreePath.toString());
        workspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(workspace);

        String containerId = "fake-" + workspaceId;
        ((FakeWorkspaceContainerRuntime) workspaceContainerRuntime).addExistingContainer(containerId, workspaceId, true);
        WorkspaceContainer workspaceContainer = new WorkspaceContainer(companyId, workspaceId, sharedProjectId);
        workspaceContainer.markRunning(containerId, "fingerprint", Instant.now());
        workspaceContainerRepository.save(workspaceContainer);
        Files.createDirectories(cacheOf(workspaceId).resolve("cargo-target/debug"));
        Files.writeString(cacheOf(workspaceId).resolve("cargo-target/debug/app"), "build output\n");
    }

    /** Feature O1: the cache lives in the company's folder, data/&lt;companyId&gt;/workspace-caches. */
    private Path cacheOf(String workspaceId) {
        return companyFolders.folderOf(companyId, com.securedev.backend.company.CompanyFolders.WORKSPACE_CACHES)
                .resolve(workspaceId);
    }

    @Test
    void workspaceDeletionReallyRemovesTheContainerRowTheContainerAndTheCache() {
        workspaceDeletionService.deleteWorkspace(workspaceId, ownerUserAccount.getUserAccountId());

        assertFalse(workspaceContainerRepository.findByCompanyIdAndWorkspaceId(companyId, workspaceId).isPresent(), "row deleted and committed (I3-B1)");
        assertTrue(workspaceContainerRuntime.findContainer("fake-" + workspaceId).isEmpty(), "container removed");
        assertFalse(Files.exists(cacheOf(workspaceId)), "private cache with build output deleted (I3-B2)");
        assertTrue(auditService.listProjectAuditEvents(sharedProjectId, 20).stream().anyMatch(auditEvent ->
                (workspaceId + ": removed (workspace deleted)").equals(auditEvent.auditTargetDescription())));
    }

    @Test
    void projectDisableReallyRemovesTheContainerRowButKeepsTheCache() {
        sharedProjectAppAccessService.disableProjectForRepository(77L, githubRepoFullName);

        assertFalse(workspaceContainerRepository.findByCompanyIdAndWorkspaceId(companyId, workspaceId).isPresent(), "row deleted and committed (I3-B1)");
        assertTrue(workspaceContainerRuntime.findContainer("fake-" + workspaceId).isEmpty(), "container removed");
        assertTrue(Files.exists(cacheOf(workspaceId)), "disabled is not deleted: the workspace may come back");
    }
}
