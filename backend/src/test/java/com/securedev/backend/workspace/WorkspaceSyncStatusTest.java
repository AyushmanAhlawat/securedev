package com.securedev.backend.workspace;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.git.LocalGitTestRepository;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.workspace.dto.WorkspaceSyncStatusResponse;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature K (K3): how far a workspace is behind the default branch, with counts per member folder. A local bare
 * repo stands in for the project's mirror. NOT @Transactional (real per-request transactions).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(WorkspaceSyncStatusTest.LocalRemoteGitConfiguration.class)
class WorkspaceSyncStatusTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(999_700L);
    private static final Path TEST_ROOT_DIRECTORY = createTestRootDirectory();

    @TestConfiguration
    static class LocalRemoteGitConfiguration {
        @Bean
        @Primary
        WorkspaceGitService localRemoteWorkspaceGitService() {
            return LocalGitTestRepository.workspaceGitServiceForRemote(
                    TEST_ROOT_DIRECTORY.resolve("remote").toUri().toString().replaceAll("/?$", "/"));
        }
    }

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
    private WorkspaceStorageLocator workspaceStorageLocator;

    @Autowired
    private WorkspaceGitService workspaceGitService;

    @Autowired
    private WorkspaceSyncService workspaceSyncService;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    @MockitoBean
    private RepositoryMirrorService repositoryMirrorService;

    private LocalGitTestRepository mirrorStandIn;
    private UserAccount ownerUserAccount;
    private UserAccount memberUserAccount;
    private String memberWorkspaceId;
    private Path memberWorkTree;

    private static Path createTestRootDirectory() {
        try {
            return Files.createTempDirectory("securedev-sync-status-test").toRealPath();
        } catch (IOException ioException) {
            throw new IllegalStateException(ioException);
        }
    }

    @AfterAll
    static void deleteTestRootDirectory() throws IOException {
        FileSystemUtils.deleteRecursively(TEST_ROOT_DIRECTORY);
    }

    @BeforeEach
    void folderMemberWithAWorkspace() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = registerOwner("ks-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("ks-member-" + uniqueSuffix);
        signInAs(ownerUserAccount);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString())).thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        when(repositoryMirrorService.hasRegularRootFileAtBranch(any(), anyString(), anyString())).thenReturn(true);

        String githubRepoName = "ks-repo-" + uniqueSuffix;
        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"ks-org\",\"githubRepoName\":\"" + githubRepoName + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        Long sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubLogin\":\"" + memberUserAccount.getGithubLogin() + "\",\"sharedFolderPath\":\"src\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/v1/projects/{id}/build-files", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileNames\":[\"package.json\"]}"))
                .andExpect(status().isOk());

        mirrorStandIn = new LocalGitTestRepository(TEST_ROOT_DIRECTORY.resolve("remote"),
                "ks-org/" + githubRepoName, TEST_ROOT_DIRECTORY.resolve("author-" + uniqueSuffix));
        mirrorStandIn.pushFile("src/App.java", "class App {}\n");
        mirrorStandIn.pushFile("package.json", "{}\n");
        when(repositoryMirrorService.findRepositoryMirrorPath(sharedProjectId))
                .thenReturn(Optional.of(mirrorStandIn.bareRepositoryPath()));

        memberWorkspaceId = "ws-ks" + uniqueSuffix;
        memberWorkTree = workspaceStorageLocator.workTreePathOf(memberWorkspaceId);
        workspaceGitService.cloneWorkspaceFromMirror(mirrorStandIn.bareRepositoryPath(), "main", "ks-org/" + githubRepoName,
                workspaceStorageLocator.gitLocationOf(memberWorkspaceId, memberWorkTree), "src", java.util.List.of("package.json"));
        Workspace memberWorkspace = new Workspace(memberWorkspaceId,
                sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(), memberUserAccount, memberWorkTree.toString());
        memberWorkspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(memberWorkspace);
    }

    @Test
    void upToDateWorkspaceReportsNothingBehind() {
        WorkspaceSyncStatusResponse syncStatus =
                workspaceSyncService.getWorkspaceSyncStatus(memberUserAccount.getUserAccountId(), memberWorkspaceId);

        assertEquals(new WorkspaceSyncStatusResponse(memberWorkspaceId, "main", "main", 0, 0, 0, 0, false), syncStatus);
    }

    @Test
    void behindCountsTotalAndInFolderChangesButNeverNames() throws IOException {
        mirrorStandIn.pushFile("src/New.java", "class New {}\n");
        mirrorStandIn.pushFile("docs/secret-plan.md", "not shared\n");
        mirrorStandIn.pushFile("ops/deploy.yml", "x\n");

        WorkspaceSyncStatusResponse syncStatus =
                workspaceSyncService.getWorkspaceSyncStatus(memberUserAccount.getUserAccountId(), memberWorkspaceId);

        assertEquals(3, syncStatus.commitsBehind());
        assertEquals(3, syncStatus.changedFilesTotal());
        assertEquals(1, syncStatus.changedFilesInYourFolder());
        assertFalse(syncStatus.toString().contains("secret-plan"), "counts only");
        assertFalse(Files.exists(memberWorkTree.resolve("src/New.java")), "status never changes the work tree");
    }

    @Test
    void uncommittedChangesAndChangedBuildFilesAreReported() throws IOException {
        Files.writeString(memberWorkTree.resolve("src/App.java"), "class App { int edited; }\n");
        Files.writeString(memberWorkTree.resolve("package.json"), "{\"edited\":true}\n");

        WorkspaceSyncStatusResponse syncStatus =
                workspaceSyncService.getWorkspaceSyncStatus(memberUserAccount.getUserAccountId(), memberWorkspaceId);

        assertEquals(2, syncStatus.uncommittedChangeCount());
        assertTrue(syncStatus.buildFilesChanged());
    }

    @Test
    void onlyTheWorkspacesOwnUserGetsAStatus() {
        ResponseStatusException refused = assertThrows(ResponseStatusException.class, () ->
                workspaceSyncService.getWorkspaceSyncStatus(ownerUserAccount.getUserAccountId(), memberWorkspaceId));
        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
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
