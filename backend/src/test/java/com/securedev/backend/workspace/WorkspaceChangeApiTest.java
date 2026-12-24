package com.securedev.backend.workspace;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.audit.dto.AuditEventResponse;
import com.securedev.backend.git.LocalGitTestRepository;
import com.securedev.backend.git.WorkspaceBranch;
import com.securedev.backend.git.WorkspaceBranchRepository;
import com.securedev.backend.git.WorkspaceGitLocation;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.githubapp.dto.GithubPullRequestResponse;
import com.securedev.backend.project.SharedProjectAppAccessService;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature F end to end: real git in temp folders, a local bare repo stands in for GitHub,
 * and the GitHub App client is mocked (GitHub is never called).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class WorkspaceChangeApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(980_000L);
    private static final String FAKE_REPOSITORY_ACCESS_TOKEN = "ghs_fakeTokenForChangeApiTest";
    private static final String FAKE_PULL_REQUEST_ACCESS_TOKEN = "ghs_fakePullRequestOnlyToken";
    private static final String GITHUB_REPO_OWNER = "f-org";
    private static final Path TEST_ROOT_DIRECTORY = createTestRootDirectory();

    /** The real git service, but "GitHub" is a local folder. */
    @TestConfiguration
    static class LocalRemoteGitConfiguration {
        @Bean
        @Primary
        WorkspaceGitService localRemoteWorkspaceGitService() {
            // Explicit trailing "/": the folder may not exist yet, so toUri() would omit it.
            return LocalGitTestRepository.workspaceGitServiceForRemote(
                    TEST_ROOT_DIRECTORY.resolve("remote").toUri().toString().replaceAll("/?$", "/"));
        }
    }

    /** Work trees and git stores of this test live in its temp folder (also inside the deletion roots). */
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
    private WorkspaceStorageLocator workspaceStorageLocator;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private SharedProjectRepository sharedProjectRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceBranchRepository workspaceBranchRepository;

    @Autowired
    private WorkspaceGitService workspaceGitService;

    @Autowired
    private AuditService auditService;

    @Autowired
    private SharedProjectAppAccessService sharedProjectAppAccessService;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private String uniqueSuffix;
    private UserAccount ownerUserAccount;
    private String githubRepoName;
    private Long sharedProjectId;
    private LocalGitTestRepository remoteRepository;
    private String ownerWorkspaceId;
    private Path ownerWorkspaceDirectoryPath;

    private static Path createTestRootDirectory() {
        try {
            return Files.createTempDirectory("securedev-change-api-test").toRealPath();
        } catch (IOException ioException) {
            throw new IllegalStateException(ioException);
        }
    }

    @AfterAll
    static void deleteTestRootDirectory() throws IOException {
        FileSystemUtils.deleteRecursively(TEST_ROOT_DIRECTORY);
    }

    @BeforeEach
    void connectProjectWithRemoteAndOwnerWorkspace() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = registerOwner("f-owner-" + uniqueSuffix);
        signInAs(ownerUserAccount);

        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString()))
                .thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString()))
                .thenReturn(FAKE_REPOSITORY_ACCESS_TOKEN);
        when(githubAppInstallationTokenProvider.getPullRequestAccessToken(any(), anyString()))
                .thenReturn(FAKE_PULL_REQUEST_ACCESS_TOKEN);

        githubRepoName = "f-repo-" + uniqueSuffix;
        String responseBody = mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"" + GITHUB_REPO_OWNER + "\",\"githubRepoName\":\""
                                + githubRepoName + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(responseBody, "$.sharedProjectId")).longValue();

        remoteRepository = new LocalGitTestRepository(TEST_ROOT_DIRECTORY.resolve("remote"), githubRepoFullName(),
                TEST_ROOT_DIRECTORY.resolve("author-" + uniqueSuffix));
        remoteRepository.pushFile("src/App.java", "class App {}\n");

        ownerWorkspaceId = "ws-o" + uniqueSuffix;
        ownerWorkspaceDirectoryPath = createReadyWorkspace(ownerWorkspaceId, ownerUserAccount, null);
    }

    // ---------- helpers ----------

    private UserAccount registerUser(String githubLogin) {
        return testTenants.user(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(), githubLogin, null);
    }

    private UserAccount registerOwner(String githubLogin) {
        return testTenants.owner(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(), githubLogin, null);
    }

    private void signInAs(UserAccount userAccount) {
        when(currentUserProvider.getCurrentUserAccountId()).thenReturn(userAccount.getUserAccountId());
    }

    private String githubRepoFullName() {
        return GITHUB_REPO_OWNER + "/" + githubRepoName;
    }

    /** A READY workspace = a real local clone (Feature H layout), registered in the DB. */
    private Path createReadyWorkspace(String workspaceId, UserAccount workspaceUserAccount, String sharedFolderPath) {
        Path workspaceDirectoryPath = workspaceStorageLocator.workTreePathOf(workspaceId);
        workspaceGitService.cloneWorkspaceFromMirror(remoteRepository.bareRepositoryPath(), "main",
                githubRepoFullName(), workspaceGitLocation(workspaceId), sharedFolderPath);
        Workspace workspace = new Workspace(workspaceId,
                sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(), workspaceUserAccount,
                workspaceDirectoryPath.toString());
        workspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(workspace);
        return workspaceDirectoryPath;
    }

    private WorkspaceGitLocation workspaceGitLocation(String workspaceId) {
        return workspaceStorageLocator.gitLocationOf(workspaceId, workspaceStorageLocator.workTreePathOf(workspaceId));
    }

    private ResultActions postJson(String urlTemplate, String workspaceId, String jsonBody) throws Exception {
        return mockMvc.perform(post(urlTemplate, workspaceId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonBody));
    }

    private String ownBranchName(UserAccount userAccount, String shortName) {
        return "securedev/" + userAccount.getGithubLogin() + "/" + shortName;
    }

    private String remoteBranchSha(String branchName) throws IOException {
        return LocalGitTestRepository.runGit(remoteRepository.bareRepositoryPath(), "rev-parse", "refs/heads/" + branchName);
    }

    private boolean remoteHasBranch(String branchName) throws IOException {
        return LocalGitTestRepository.runGit(remoteRepository.bareRepositoryPath(), "branch", "--list", branchName)
                .contains(branchName);
    }

    private List<AuditEventResponse> projectAuditEvents() {
        return auditService.listProjectAuditEvents(sharedProjectId, 100);
    }

    // ---------- tests ----------

    /** BS-B2: a password account without a linked GitHub identity links it first; nothing is created as "null". */
    @Test
    void branchCommitPushAndPullRequestNeedALinkedGithubIdentity() throws Exception {
        postJson("/api/v1/workspaces/{id}/branches", ownerWorkspaceId, "{\"name\":\"before-unlink\"}")
                .andExpect(status().isCreated());
        Files.writeString(ownerWorkspaceDirectoryPath.resolve("README.md"), "edited\n");
        ownerUserAccount.unlinkGithubIdentity();
        String linkFirst = "Link your GitHub account first (Settings → Profile) to create branches, commit, push or open "
                + "pull requests";
        postJson("/api/v1/workspaces/{id}/branches", ownerWorkspaceId, "{\"name\":\"after-unlink\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(linkFirst));
        postJson("/api/v1/workspaces/{id}/commits", ownerWorkspaceId, "{\"message\":\"m\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(linkFirst));
        postJson("/api/v1/workspaces/{id}/push", ownerWorkspaceId, "{}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(linkFirst));
        postJson("/api/v1/workspaces/{id}/pull-requests", ownerWorkspaceId, "{\"title\":\"t\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(linkFirst));
        // Reading and discarding still work.
        mockMvc.perform(get("/api/v1/workspaces/{id}/changes", ownerWorkspaceId)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].path").value("README.md"));
        postJson("/api/v1/workspaces/{id}/changes/discard", ownerWorkspaceId, "{\"paths\":[\"README.md\"]}")
                .andExpect(status().isOk());
        assertFalse(remoteHasBranch(ownBranchName(ownerUserAccount, "before-unlink")));
    }

    @Test
    void ownerBranchCommitPushAndPullRequestWithAuditTrail() throws Exception {
        String branchName = ownBranchName(ownerUserAccount, "f-test");
        postJson("/api/v1/workspaces/{id}/branches", ownerWorkspaceId, "{\"name\":\"f-test\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.branchName").value(branchName))
                .andExpect(jsonPath("$.baseBranchName").value("main"));

        Files.writeString(ownerWorkspaceDirectoryPath.resolve("README.md"), "edited in SecureDev\n");
        mockMvc.perform(get("/api/v1/workspaces/{id}/changes", ownerWorkspaceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].path").value("README.md"))
                .andExpect(jsonPath("$[0].changeType").value("MODIFIED"));
        String diffJson = mockMvc.perform(get("/api/v1/workspaces/{id}/diff", ownerWorkspaceId).param("path", "README.md"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(JsonPath.<String>read(diffJson, "$.diffText").contains("+edited in SecureDev"));

        String commitJson = postJson("/api/v1/workspaces/{id}/commits", ownerWorkspaceId,
                "{\"message\":\"Update README\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.branchName").value(branchName))
                .andReturn().getResponse().getContentAsString();
        String commitSha = JsonPath.read(commitJson, "$.commitSha");

        postJson("/api/v1/workspaces/{id}/push", ownerWorkspaceId, "{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.branchName").value(branchName))
                .andExpect(jsonPath("$.commitSha").value(commitSha));
        assertEquals(commitSha, remoteBranchSha(branchName));
        assertEquals(ownerUserAccount.getGithubLogin() + " <" + ownerUserAccount.getGithubUserId() + "+"
                        + ownerUserAccount.getGithubLogin() + "@users.noreply.github.com>",
                LocalGitTestRepository.runGit(remoteRepository.bareRepositoryPath(),
                        "log", "-1", "--format=%an <%ae>", "refs/heads/" + branchName));

        // Feature H layout: no .git in the work tree, git data only in the store.
        Path ownerGitStorePath = workspaceStorageLocator.gitStorePathOf(ownerWorkspaceId);
        assertFalse(Files.exists(ownerWorkspaceDirectoryPath.resolve(".git"), LinkOption.NOFOLLOW_LINKS));
        assertTrue(Files.isDirectory(ownerGitStorePath));
        // Token never reaches disk, and the push URL was not saved.
        String workspaceGitConfig = Files.readString(ownerGitStorePath.resolve("config"));
        assertFalse(workspaceGitConfig.toLowerCase(Locale.ROOT).contains("extraheader"));
        assertFalse(workspaceGitConfig.contains("x-access-token"));
        assertFalse(workspaceGitConfig.contains("file:"));
        try (Stream<Path> gitFilePaths = Files.walk(ownerGitStorePath)) {
            for (Path gitFilePath : gitFilePaths.filter(Files::isRegularFile).toList()) {
                assertFalse(new String(Files.readAllBytes(gitFilePath), StandardCharsets.ISO_8859_1)
                        .contains(FAKE_REPOSITORY_ACCESS_TOKEN), "token in " + gitFilePath);
            }
        }

        when(githubAppClient.createPullRequest(anyString(), anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString()))
                .thenReturn(new GithubPullRequestResponse(7, "https://github.com/f-org/repo/pull/7"));
        postJson("/api/v1/workspaces/{id}/pull-requests", ownerWorkspaceId, "{\"title\":\"Update README\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pullRequestNumber").value(7))
                .andExpect(jsonPath("$.headBranchName").value(branchName))
                .andExpect(jsonPath("$.baseBranchName").value("main"));
        verify(githubAppClient).createPullRequest(eq(GITHUB_REPO_OWNER), eq(githubRepoName), eq(branchName),
                eq("main"), eq("Update README"), contains("Opened via SecureDev by @" + ownerUserAccount.getGithubLogin()),
                eq(FAKE_PULL_REQUEST_ACCESS_TOKEN));

        // Spring 7 throws a generic HttpClientErrorException for 422 (no UnprocessableEntity subclass).
        // Duplicate PR / no new commits → 409; permission problems (403/404) → 502 with the hint.
        doThrow(new HttpClientErrorException(HttpStatusCode.valueOf(422), "Unprocessable Content"))
                .when(githubAppClient).createPullRequest(anyString(), anyString(), anyString(), anyString(),
                        anyString(), anyString(), anyString());
        postJson("/api/v1/workspaces/{id}/pull-requests", ownerWorkspaceId, "{\"title\":\"Update README\"}")
                .andExpect(status().isConflict())
                .andExpect(result -> assertTrue(String.valueOf(result.getResolvedException().getMessage())
                        .contains("one may already exist")));
        doThrow(new HttpClientErrorException(HttpStatusCode.valueOf(403), "Forbidden"))
                .when(githubAppClient).createPullRequest(anyString(), anyString(), anyString(), anyString(),
                        anyString(), anyString(), anyString());
        postJson("/api/v1/workspaces/{id}/pull-requests", ownerWorkspaceId, "{\"title\":\"Update README\"}")
                .andExpect(status().isBadGateway())
                .andExpect(result -> assertTrue(String.valueOf(result.getResolvedException().getMessage())
                        .contains("Pull requests: write")));
        doThrow(new HttpServerErrorException(HttpStatusCode.valueOf(500), "Internal Server Error"))
                .when(githubAppClient).createPullRequest(anyString(), anyString(), anyString(), anyString(),
                        anyString(), anyString(), anyString());
        postJson("/api/v1/workspaces/{id}/pull-requests", ownerWorkspaceId, "{\"title\":\"Update README\"}")
                .andExpect(status().isBadGateway())
                .andExpect(result -> assertFalse(String.valueOf(result.getResolvedException().getMessage())
                        .contains("Pull requests: write"), "no permission hint for a GitHub server error"));

        List<AuditEventResponse> auditEvents = projectAuditEvents();
        List<String> auditEventTypes = auditEvents.stream().map(AuditEventResponse::auditEventType).toList();
        assertTrue(auditEventTypes.containsAll(
                List.of("BRANCH_CREATED", "COMMIT_CREATED", "BRANCH_PUSHED", "PULL_REQUEST_OPENED")));
        assertTrue(auditEvents.stream().anyMatch(auditEvent -> "COMMIT_CREATED".equals(auditEvent.auditEventType())
                && (branchName + " @ " + commitSha).equals(auditEvent.auditTargetDescription())));
        assertTrue(auditEvents.stream().anyMatch(auditEvent -> "PULL_REQUEST_OPENED".equals(auditEvent.auditEventType())
                && (branchName + " -> main PR #7").equals(auditEvent.auditTargetDescription())));
        assertTrue(auditEvents.stream().noneMatch(auditEvent -> String.valueOf(auditEvent.auditTargetDescription())
                .contains("ghs_")), "no token in the audit log");
    }

    /** Feature G: GitHub took the App's access away → every repo-using call is 409 until the owner reconnects. */
    @Test
    void disabledProjectAnswers409UntilTheOwnerReconnects() throws Exception {
        assertTrue(sharedProjectAppAccessService.disableProjectForRepository(1L, githubRepoFullName()));

        mockMvc.perform(post("/api/v1/workspaces").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sharedProjectId\":" + sharedProjectId + "}"))
                .andExpect(status().isConflict())
                .andExpect(result -> assertEquals("This project's GitHub access was removed by the owner",
                        ((ResponseStatusException) result.getResolvedException()).getReason()));
        mockMvc.perform(get("/api/v1/workspaces/{id}", ownerWorkspaceId))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/api/v1/workspaces/{id}/files/content", ownerWorkspaceId).param("path", "README.md"))
                .andExpect(status().isConflict());
        postJson("/api/v1/workspaces/{id}/push", ownerWorkspaceId, "{}")
                .andExpect(status().isConflict());

        // Still readable: the owner can see the status and the audit log explaining it.
        mockMvc.perform(get("/api/v1/projects/{id}", sharedProjectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sharedProjectStatus").value("APP_ACCESS_REMOVED"));
        mockMvc.perform(get("/api/v1/projects/{id}/audit-events", sharedProjectId))
                .andExpect(status().isOk());

        // Nobody else can take the repo over while it is disabled.
        signInAs(registerUser("f-taker-" + uniqueSuffix));
        mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"" + GITHUB_REPO_OWNER + "\",\"githubRepoName\":\""
                                + githubRepoName + "\"}"))
                .andExpect(status().isConflict());

        // The owner reconnects (App reinstalled → new installation id): same project, ACTIVE again.
        signInAs(ownerUserAccount);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(2L));
        testTenants.linkGithubInstallation(companyId, 2L);
        mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"" + GITHUB_REPO_OWNER + "\",\"githubRepoName\":\""
                                + githubRepoName + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sharedProjectId").value(sharedProjectId))
                .andExpect(jsonPath("$.sharedProjectStatus").value("ACTIVE"));
        assertEquals(2L, sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow().getGithubAppInstallationId());
        mockMvc.perform(get("/api/v1/workspaces/{id}", ownerWorkspaceId))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/workspaces/{id}/files/content", ownerWorkspaceId).param("path", "README.md"))
                .andExpect(status().isOk());

        List<String> auditEventTypes = projectAuditEvents().stream().map(AuditEventResponse::auditEventType).toList();
        assertTrue(auditEventTypes.containsAll(List.of("PROJECT_DISABLED", "PROJECT_ENABLED")));
    }

    @Test
    void defaultBranchCannotBeCommittedOrPushed() throws Exception {
        Files.writeString(ownerWorkspaceDirectoryPath.resolve("README.md"), "edit on main\n");
        postJson("/api/v1/workspaces/{id}/commits", ownerWorkspaceId, "{\"message\":\"on main\"}")
                .andExpect(status().isForbidden());
        postJson("/api/v1/workspaces/{id}/push", ownerWorkspaceId, "{\"branchName\":\"main\"}")
                .andExpect(status().isForbidden());
        postJson("/api/v1/workspaces/{id}/pull-requests", ownerWorkspaceId,
                "{\"title\":\"t\",\"branchName\":\"main\"}")
                .andExpect(status().isForbidden());
        assertEquals(LocalGitTestRepository.runGit(remoteRepository.bareRepositoryPath(), "rev-parse", "main"),
                LocalGitTestRepository.runGitInWorkspace(workspaceGitLocation(ownerWorkspaceId), "rev-parse", "HEAD"),
                "nothing was committed on main");
        assertTrue(projectAuditEvents().stream().anyMatch(auditEvent ->
                "ACCESS_DENIED".equals(auditEvent.auditEventType())
                        && "default branch: main".equals(auditEvent.auditTargetDescription())));
    }

    @Test
    void anotherUsersBranchCannotBePushedOrUsedForPullRequest() throws Exception {
        UserAccount otherUserAccount = registerUser("f-other-" + uniqueSuffix);
        String otherUsersBranchName = ownBranchName(otherUserAccount, "theirs");
        workspaceBranchRepository.save(new WorkspaceBranch(companyId, "ws-other", sharedProjectId, otherUsersBranchName,
                otherUserAccount.getUserAccountId(), "main"));
        // Even with the branch present locally, only ownership decides.
        LocalGitTestRepository.runGitInWorkspace(workspaceGitLocation(ownerWorkspaceId), "branch", otherUsersBranchName);

        postJson("/api/v1/workspaces/{id}/push", ownerWorkspaceId,
                "{\"branchName\":\"" + otherUsersBranchName + "\"}")
                .andExpect(status().isForbidden());
        postJson("/api/v1/workspaces/{id}/pull-requests", ownerWorkspaceId,
                "{\"title\":\"t\",\"branchName\":\"" + otherUsersBranchName + "\"}")
                .andExpect(status().isForbidden());
        // A branch nobody created in SecureDev is refused too.
        postJson("/api/v1/workspaces/{id}/push", ownerWorkspaceId, "{\"branchName\":\"feature/unregistered\"}")
                .andExpect(status().isForbidden());
        postJson("/api/v1/workspaces/{id}/push", ownerWorkspaceId, "{\"branchName\":\"-f\"}")
                .andExpect(status().isBadRequest());

        assertFalse(remoteHasBranch(otherUsersBranchName));
        verify(githubAppClient, never()).createPullRequest(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString());
    }

    @Test
    void memberCannotCommitOutsideTheSharedFolder() throws Exception {
        UserAccount memberUserAccount = registerUser("f-member-" + uniqueSuffix);
        postJson("/api/v1/projects/{id}/members", String.valueOf(sharedProjectId),
                "{\"githubLogin\":\"" + memberUserAccount.getGithubLogin() + "\",\"sharedFolderPath\":\"src\"}")
                .andExpect(status().isCreated());
        String memberWorkspaceId = "ws-m" + uniqueSuffix;
        Path memberWorkspaceDirectoryPath = createReadyWorkspace(memberWorkspaceId, memberUserAccount, "src");
        assertFalse(Files.exists(memberWorkspaceDirectoryPath.resolve("README.md")), "sparse: only src on disk");
        signInAs(memberUserAccount);
        postJson("/api/v1/workspaces/{id}/branches", memberWorkspaceId, "{\"name\":\"m-fix\"}")
                .andExpect(status().isCreated());

        Files.writeString(memberWorkspaceDirectoryPath.resolve("README.md"), "outside the share\n");
        postJson("/api/v1/workspaces/{id}/commits", memberWorkspaceId,
                "{\"message\":\"x\",\"paths\":[\"README.md\"]}")
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/workspaces/{id}/changes", memberWorkspaceId))
                .andExpect(status().isForbidden());

        LocalGitTestRepository.runGitInWorkspace(workspaceGitLocation(memberWorkspaceId), "checkout", "--", "README.md");
        Files.writeString(memberWorkspaceDirectoryPath.resolve("src/App.java"), "class App { int fixed; }\n");
        postJson("/api/v1/workspaces/{id}/commits", memberWorkspaceId,
                "{\"message\":\"x\",\"paths\":[\"../outside\"]}")
                .andExpect(status().isBadRequest());
        postJson("/api/v1/workspaces/{id}/commits", memberWorkspaceId,
                "{\"message\":\"x\",\"paths\":[\".git/config\"]}")
                .andExpect(status().isBadRequest());
        postJson("/api/v1/workspaces/{id}/commits", memberWorkspaceId,
                "{\"message\":\"Fix App\",\"paths\":[\"src/App.java\"]}")
                .andExpect(status().isCreated());
        postJson("/api/v1/workspaces/{id}/push", memberWorkspaceId, "")
                .andExpect(status().isOk());
        assertTrue(remoteHasBranch(ownBranchName(memberUserAccount, "m-fix")));
    }

    @Test
    void invalidRequestsAndWorkspaceNotReadyAreRejected() throws Exception {
        postJson("/api/v1/workspaces/{id}/branches", ownerWorkspaceId, "{\"name\":\"../evil\"}")
                .andExpect(status().isBadRequest());
        postJson("/api/v1/workspaces/{id}/branches", ownerWorkspaceId, "{\"name\":\"ok\"}")
                .andExpect(status().isCreated());
        postJson("/api/v1/workspaces/{id}/branches", ownerWorkspaceId, "{\"name\":\"ok\"}")
                .andExpect(status().isConflict());

        Files.writeString(ownerWorkspaceDirectoryPath.resolve("README.md"), "x\n");
        postJson("/api/v1/workspaces/{id}/commits", ownerWorkspaceId, "{\"message\":\"\"}")
                .andExpect(status().isBadRequest());
        postJson("/api/v1/workspaces/{id}/commits", ownerWorkspaceId,
                "{\"message\":\"" + "m".repeat(501) + "\"}")
                .andExpect(status().isBadRequest());

        // PR before push → 409; unknown base → 400; base == head → 400.
        postJson("/api/v1/workspaces/{id}/commits", ownerWorkspaceId, "{\"message\":\"c\"}")
                .andExpect(status().isCreated());
        postJson("/api/v1/workspaces/{id}/pull-requests", ownerWorkspaceId, "{\"title\":\"t\"}")
                .andExpect(status().isConflict());
        postJson("/api/v1/workspaces/{id}/pull-requests", ownerWorkspaceId,
                "{\"title\":\"t\",\"baseBranchName\":\"does-not-exist\"}")
                .andExpect(status().isBadRequest());
        String ownBranchName = ownBranchName(ownerUserAccount, "ok");
        postJson("/api/v1/workspaces/{id}/pull-requests", ownerWorkspaceId,
                "{\"title\":\"t\",\"baseBranchName\":\"" + ownBranchName + "\"}")
                .andExpect(status().isBadRequest());

        Workspace ownerWorkspace = workspaceRepository.findByCompanyIdAndWorkspaceId(companyId, ownerWorkspaceId).orElseThrow();
        ownerWorkspace.setStatus(WorkspaceStatus.CREATING);
        workspaceRepository.save(ownerWorkspace);
        postJson("/api/v1/workspaces/{id}/branches", ownerWorkspaceId, "{\"name\":\"later\"}")
                .andExpect(status().isConflict());
    }

    /** Feature H: ".git" in any case and position is refused on every route; file responses are never cached. */
    @Test
    void gitPathsAreRefusedEverywhereAndFileResponsesAreNotCached() throws Exception {
        // On its own branch, so commits get past the branch check and reach the path check.
        postJson("/api/v1/workspaces/{id}/branches", ownerWorkspaceId, "{\"name\":\"h-paths\"}")
                .andExpect(status().isCreated());
        Files.writeString(ownerWorkspaceDirectoryPath.resolve("README.md"), "changed\n");
        for (String gitPath : List.of(".git", ".git/config", ".GIT/config", "src/../.Git/HEAD", ".git/../README.md")) {
            mockMvc.perform(get("/api/v1/workspaces/{id}/files", ownerWorkspaceId).param("path", gitPath))
                    .andExpect(status().isNotFound());
            mockMvc.perform(get("/api/v1/workspaces/{id}/files/content", ownerWorkspaceId).param("path", gitPath))
                    .andExpect(status().isNotFound());
            mockMvc.perform(put("/api/v1/workspaces/{id}/files/content", ownerWorkspaceId).param("path", gitPath)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"x\"}"))
                    .andExpect(status().isNotFound());
            mockMvc.perform(get("/api/v1/workspaces/{id}/diff", ownerWorkspaceId).param("path", gitPath))
                    .andExpect(status().isBadRequest());
            postJson("/api/v1/workspaces/{id}/commits", ownerWorkspaceId,
                    "{\"message\":\"x\",\"paths\":[\"" + gitPath + "\"]}")
                    .andExpect(status().isBadRequest());
        }

        mockMvc.perform(get("/api/v1/workspaces/{id}/files", ownerWorkspaceId))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        mockMvc.perform(get("/api/v1/workspaces/{id}/files/content", ownerWorkspaceId).param("path", "README.md"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        mockMvc.perform(put("/api/v1/workspaces/{id}/files/content", ownerWorkspaceId).param("path", "README.md")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"saved\\n\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void someoneElsesWorkspaceIsNotFound() throws Exception {
        UserAccount strangerUserAccount = registerUser("f-stranger-" + uniqueSuffix);
        signInAs(strangerUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/changes", ownerWorkspaceId))
                .andExpect(status().isNotFound());
        postJson("/api/v1/workspaces/{id}/push", ownerWorkspaceId, "{}")
                .andExpect(status().isNotFound());
    }
}
