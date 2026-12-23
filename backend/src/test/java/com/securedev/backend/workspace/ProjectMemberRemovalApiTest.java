package com.securedev.backend.workspace;

import org.junit.jupiter.api.BeforeEach;
import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.git.LocalGitTestRepository;
import com.securedev.backend.git.WorkspaceBranch;
import com.securedev.backend.git.WorkspaceBranchRepository;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature H (H9): removing a member deletes that member's workspace (row, files, git store) and nothing else.
 * NOT @Transactional: the folders and the audit event are handled only after the removal commits.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ProjectMemberRemovalApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    @BeforeEach
    void inAFreshCompany() {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
    }

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(990_000L);
    private static final String GITHUB_REPO_OWNER = "h-org";
    private static final Path TEST_ROOT_DIRECTORY = createTestRootDirectory();

    @DynamicPropertySource
    static void workspaceStorageRoots(DynamicPropertyRegistry dynamicPropertyRegistry) {
        dynamicPropertyRegistry.add("securedev.git.workspace-root-directory",
                () -> TEST_ROOT_DIRECTORY.resolve("workspaces").toString());
        dynamicPropertyRegistry.add("securedev.git.workspace-store-root-directory",
                () -> TEST_ROOT_DIRECTORY.resolve("git-workspace-stores").toString());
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
    private WorkspaceBranchRepository workspaceBranchRepository;

    @Autowired
    private WorkspaceStorageLocator workspaceStorageLocator;

    @Autowired
    private WorkspaceGitService workspaceGitService;

    @Autowired
    private AuditService auditService;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private static Path createTestRootDirectory() {
        try {
            return Files.createTempDirectory("securedev-member-removal-test").toRealPath();
        } catch (IOException ioException) {
            throw new IllegalStateException(ioException);
        }
    }

    @AfterAll
    static void deleteTestRootDirectory() throws IOException {
        FileSystemUtils.deleteRecursively(TEST_ROOT_DIRECTORY);
    }

    @Test
    void removingAMemberDeletesOnlyThatMembersWorkspace() throws Exception {
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        UserAccount ownerUserAccount = registerOwner("h-owner-" + uniqueSuffix);
        UserAccount memberUserAccount = registerUser("h-member-" + uniqueSuffix);
        signInAs(ownerUserAccount);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString()))
                .thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");

        String githubRepoName = "h-repo-" + uniqueSuffix;
        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"" + GITHUB_REPO_OWNER + "\",\"githubRepoName\":\""
                                + githubRepoName + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        String memberJson = mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubLogin\":\"" + memberUserAccount.getGithubLogin()
                                + "\",\"sharedFolderPath\":\"src\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long projectMemberId = ((Number) JsonPath.read(memberJson, "$.projectMemberId")).longValue();

        LocalGitTestRepository remoteRepository = new LocalGitTestRepository(TEST_ROOT_DIRECTORY.resolve("remote"),
                GITHUB_REPO_OWNER + "/" + githubRepoName, TEST_ROOT_DIRECTORY.resolve("author-" + uniqueSuffix));
        remoteRepository.pushFile("src/App.java", "class App {}\n");
        String ownerWorkspaceId = "ws-ho" + uniqueSuffix;
        String memberWorkspaceId = "ws-hm" + uniqueSuffix;
        createReadyWorkspace(remoteRepository, ownerWorkspaceId, sharedProjectId, ownerUserAccount, null);
        createReadyWorkspace(remoteRepository, memberWorkspaceId, sharedProjectId, memberUserAccount, "src");
        String memberBranchName = "securedev/" + memberUserAccount.getGithubLogin() + "/pushed";
        workspaceBranchRepository.save(new WorkspaceBranch(companyId, memberWorkspaceId, sharedProjectId, memberBranchName,
                memberUserAccount.getUserAccountId(), "main"));

        mockMvc.perform(delete("/api/v1/projects/{id}/members/{memberId}", sharedProjectId, projectMemberId))
                .andExpect(status().isNoContent());

        assertFalse(workspaceRepository.existsByCompanyIdAndWorkspaceId(companyId, memberWorkspaceId), "member's workspace row deleted");
        assertFalse(Files.exists(workspaceStorageLocator.workTreePathOf(memberWorkspaceId)), "member's files deleted");
        assertFalse(Files.exists(workspaceStorageLocator.gitStorePathOf(memberWorkspaceId)), "member's git store deleted");
        assertTrue(workspaceRepository.existsByCompanyIdAndWorkspaceId(companyId, ownerWorkspaceId), "owner's workspace kept");
        assertTrue(Files.exists(workspaceStorageLocator.workTreePathOf(ownerWorkspaceId).resolve("README.md")));
        assertTrue(Files.isDirectory(workspaceStorageLocator.gitStorePathOf(ownerWorkspaceId)));
        assertTrue(workspaceBranchRepository.findByCompanyIdAndSharedProjectIdAndBranchName(companyId, sharedProjectId, memberBranchName)
                .isPresent(), "workspace_branches row kept for the audit trail");
        assertTrue(auditService.listProjectAuditEvents(sharedProjectId, 50).stream().anyMatch(auditEvent ->
                "WORKSPACE_DELETED".equals(auditEvent.auditEventType())
                        && memberWorkspaceId.equals(auditEvent.auditTargetDescription())));

        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}", memberWorkspaceId))
                .andExpect(status().isNotFound());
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

    private void createReadyWorkspace(LocalGitTestRepository remoteRepository, String workspaceId,
                                      Long sharedProjectId, UserAccount workspaceUserAccount, String sharedFolderPath) {
        Path workTreePath = workspaceStorageLocator.workTreePathOf(workspaceId);
        workspaceGitService.cloneWorkspaceFromMirror(remoteRepository.bareRepositoryPath(), "main",
                GITHUB_REPO_OWNER + "/repo", workspaceStorageLocator.gitLocationOf(workspaceId, workTreePath),
                sharedFolderPath);
        Workspace workspace = new Workspace(workspaceId,
                sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(), workspaceUserAccount,
                workTreePath.toString());
        workspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(workspace);
    }
}
