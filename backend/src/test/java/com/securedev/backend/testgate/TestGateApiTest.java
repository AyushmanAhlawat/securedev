package com.securedev.backend.testgate;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.audit.dto.AuditEventResponse;
import com.securedev.backend.company.TestTenants;
import com.securedev.backend.git.LocalGitTestRepository;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.terminal.RunningWorkspaceContainer;
import com.securedev.backend.terminal.WorkspaceContainerService;
import com.securedev.backend.user.CompanyRole;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.workspace.Workspace;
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
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature T through the API, with real git ("GitHub" is a local folder) and the runner mocked (its own real-Docker
 * test covers running): the tests section per role, starting runs and their limits, and the gate on push and pull
 * request in every mode, with and without bypass.
 */
@SpringBootTest(properties = {"securedev.tests.min-interval=0s", "securedev.tests.max-per-hour=6"})
@AutoConfigureMockMvc
@Transactional
class TestGateApiTest {

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(1_700_000L);
    private static final String REPO_OWNER = "t-org";
    private static final Path TEST_ROOT = createTestRoot();

    @TestConfiguration
    static class LocalRemoteGitConfiguration {
        @Bean
        @Primary
        WorkspaceGitService localRemoteWorkspaceGitService() {
            return LocalGitTestRepository.workspaceGitServiceForRemote(
                    TEST_ROOT.resolve("remote").toUri().toString().replaceAll("/?$", "/"));
        }
    }

    @DynamicPropertySource
    static void workspaceStorageRoots(DynamicPropertyRegistry registry) {
        registry.add("securedev.git.workspace-root-directory", () -> TEST_ROOT.resolve("workspaces").toString());
        registry.add("securedev.git.workspace-store-root-directory", () -> TEST_ROOT.resolve("git-workspace-stores").toString());
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private TestTenants testTenants;
    @Autowired private WorkspaceStorageLocator workspaceStorageLocator;
    @Autowired private WorkspaceGitService workspaceGitService;
    @Autowired private SharedProjectRepository sharedProjectRepository;
    @Autowired private WorkspaceRepository workspaceRepository;
    @Autowired private WorkspaceTestRunRepository workspaceTestRunRepository;
    @Autowired private AuditService auditService;

    @Autowired private com.securedev.backend.toolchain.ProjectToolchainService projectToolchainService;
    @MockitoBean private CurrentUserProvider currentUserProvider;
    @MockitoBean private GithubAppClient githubAppClient;
    @MockitoBean private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;
    @MockitoBean private WorkspaceContainerService workspaceContainerService;
    @MockitoBean private WorkspaceTestRunner workspaceTestRunner;

    private Long companyId;
    private String suffix;
    private UserAccount owner;
    private UserAccount developer;
    private Long projectId;
    private LocalGitTestRepository remote;
    private String repoName;

    @BeforeEach
    void projectWithARemote() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        suffix = UUID.randomUUID().toString().substring(0, 8);
        owner = testTenants.owner(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(), "t-owner-" + suffix, null);
        developer = testTenants.user(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(), "t-dev-" + suffix, null);
        developer.assignRole(CompanyRole.DEVELOPER, null);
        signInAs(owner);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString())).thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        when(workspaceContainerService.ensureWorkspaceContainerRunning(anyLong(), anyString()))
                .thenAnswer(call -> new RunningWorkspaceContainer(call.getArgument(1), "c-test", projectId));
        when(workspaceTestRunner.startInBackground(anyLong(), anyString(), any())).thenReturn(true);
        repoName = "t-repo-" + suffix;
        projectId = ((Number) JsonPath.read(postJson("/api/v1/projects", "{\"githubRepoOwner\":\"" + REPO_OWNER
                + "\",\"githubRepoName\":\"" + repoName + "\"}").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.sharedProjectId")).longValue();
        remote = new LocalGitTestRepository(TEST_ROOT.resolve("remote"), REPO_OWNER + "/" + repoName,
                TEST_ROOT.resolve("author-" + suffix));
        remote.pushFile("src/App.java", "class App {}\n");
        postJson("/api/v1/projects/" + projectId + "/members", "{\"githubLogin\":\"" + developer.getGithubLogin()
                + "\",\"sharedFolderPath\":\"src\"}").andExpect(status().isCreated());
    }

    @AfterAll
    static void removeTestRoot() throws IOException {
        FileSystemUtils.deleteRecursively(TEST_ROOT);
    }

    // ---------- the project's Tests section ----------

    @Test
    void theTestsSectionPerRole() throws Exception {
        mockMvc.perform(get("/api/v1/projects/{id}/tests", projectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gateMode").value("OFF"))
                .andExpect(jsonPath("$.confirmed").doesNotExist())
                .andExpect(jsonPath("$.canManage").value(true))
                .andExpect(jsonPath("$.canBypass").value(true));
        putJson("/api/v1/projects/" + projectId + "/tests", "{\"commands\":[\"npm test\"],\"timeoutMinutes\":\"x\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Test definition refused: test.timeoutMinutes: a whole number from 1 to 60"));
        putJson("/api/v1/projects/" + projectId + "/tests", "{\"commands\":[\"npm ci\",\"npm test\"],\"folder\":\"web\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.confirmed.version").value(1))
                .andExpect(jsonPath("$.confirmed.commands[1]").value("npm test"))
                .andExpect(jsonPath("$.confirmed.timeoutMinutes").value(10))
                .andExpect(jsonPath("$.gateMode").value("REQUIRED"))
                .andExpect(jsonPath("$.gateModeSetting").doesNotExist());
        putJson("/api/v1/projects/" + projectId + "/tests/gate-mode", "{\"mode\":\"warn\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.gateMode").value("WARN"));
        putJson("/api/v1/projects/" + projectId + "/tests/gate-mode", "{\"mode\":\"SOMETIMES\"}").andExpect(status().isBadRequest());
        assertEquals(List.of("REQUIRED -> WARN", "v1 confirmed: 2 commands, timeout 600s"),
                auditTargets("TEST_GATE_MODE_CHANGED", "TEST_DEFINITION_CONFIRMED"));

        signInAs(developer);
        mockMvc.perform(get("/api/v1/projects/{id}/tests", projectId))
                .andExpect(jsonPath("$.confirmed.commands[0]").value("npm ci"))
                .andExpect(jsonPath("$.canManage").value(false))
                .andExpect(jsonPath("$.canBypass").value(false));
        putJson("/api/v1/projects/" + projectId + "/tests", "{\"commands\":[\"true\"]}").andExpect(status().isForbidden());
        putJson("/api/v1/projects/" + projectId + "/tests/gate-mode", "{\"mode\":\"OFF\"}").andExpect(status().isForbidden());
        developer.assignRole(CompanyRole.VIEWER, null);
        putJson("/api/v1/projects/" + projectId + "/tests/gate-mode", "{\"mode\":\"OFF\"}").andExpect(status().isForbidden());
        signInAs(testTenants.user(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(), "t-out-" + suffix, null));
        mockMvc.perform(get("/api/v1/projects/{id}/tests", projectId)).andExpect(status().isNotFound());
    }

    // ---------- runs ----------

    @Test
    void aRunRecordsTheCommitAndCleanTreeAndHasItsLimits() throws Exception {
        String workspaceId = readyWorkspace(owner, null);
        postJson("/api/v1/workspaces/" + workspaceId + "/test-runs", "").andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(WorkspaceTestRunServiceImpl.NO_TESTS_MESSAGE));
        confirmTests();
        String head = headOf(workspaceId);
        postJson("/api/v1/workspaces/" + workspaceId + "/test-runs", "").andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.commitSha").value(head))
                .andExpect(jsonPath("$.cleanWorkTree").value(true));
        verify(workspaceTestRunner).startInBackground(anyLong(), org.mockito.ArgumentMatchers.eq("c-test"),
                org.mockito.ArgumentMatchers.eq(new TestDefinition(List.of("npm test"), null, 600)));
        postJson("/api/v1/workspaces/" + workspaceId + "/test-runs", "").andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(WorkspaceTestRunServiceImpl.ALREADY_RUNNING_MESSAGE));
        for (int run = 0; run < 5; run++) {
            finishNewestRun(workspaceId, TestRunState.FAILED);
            postJson("/api/v1/workspaces/" + workspaceId + "/test-runs", "").andExpect(status().isAccepted());
        }
        finishNewestRun(workspaceId, TestRunState.PASSED);
        postJson("/api/v1/workspaces/" + workspaceId + "/test-runs", "").andExpect(status().isTooManyRequests());

        Long runId = workspaceTestRunRepository.findFirstByCompanyIdAndWorkspaceIdOrderByWorkspaceTestRunIdDesc(
                companyId, workspaceId).orElseThrow().getWorkspaceTestRunId();
        mockMvc.perform(get("/api/v1/workspaces/{id}/test-runs/{runId}", workspaceId, runId))
                .andExpect(jsonPath("$.log").value("the log"))
                .andExpect(jsonPath("$.status").value("PASSED"));
        mockMvc.perform(get("/api/v1/workspaces/{id}/test-runs", workspaceId))
                .andExpect(jsonPath("$.runs.length()").value(6))
                .andExpect(jsonPath("$.runs[0].log").doesNotExist())
                .andExpect(jsonPath("$.gate.verdict").value("PASSED"))
                .andExpect(jsonPath("$.gate.blocked").value(false));

        // Someone else's workspace and its runs stay hidden; a viewer can't start runs.
        signInAs(developer);
        mockMvc.perform(get("/api/v1/workspaces/{id}/test-runs/{runId}", workspaceId, runId)).andExpect(status().isNotFound());
        postJson("/api/v1/workspaces/" + workspaceId + "/test-runs", "").andExpect(status().isNotFound());
        String developerWorkspace = readyWorkspace(developer, "src");
        mockMvc.perform(get("/api/v1/workspaces/{id}/test-runs/{runId}", developerWorkspace, runId)).andExpect(status().isNotFound());
        developer.assignRole(CompanyRole.VIEWER, null);
        postJson("/api/v1/workspaces/" + developerWorkspace + "/test-runs", "").andExpect(status().isForbidden());
        assertTrue(auditTargets("TEST_RUN_STARTED").getFirst().startsWith(workspaceId + ": " + head.substring(0, 7) + ", 1 commands"));
    }

    @Test
    void aMissingToolIsProposedOnceAndHomeShowsTheLastResult() throws Exception {
        assertTrue(projectToolchainService.proposeMissingToolchain(projectId, "node", "22"));
        assertFalse(projectToolchainService.proposeMissingToolchain(projectId, "node", "20"), "already proposed");
        assertTrue(projectToolchainService.proposeMissingToolchain(projectId, "java", "21"), "T-G1: the pinned JDK");
        assertFalse(projectToolchainService.proposeMissingToolchain(projectId, "gradle", "8"), "no Gradle toolchain");
        mockMvc.perform(get("/api/v1/projects/{id}/toolchains", projectId))
                .andExpect(jsonPath("$.proposed[*].tool").value(org.hamcrest.Matchers.contains("java", "node")))
                .andExpect(jsonPath("$.proposed[1].requestedVersion").value("22"));

        confirmTests();
        String workspaceId = readyWorkspace(owner, null);
        startRun(workspaceId);
        finishNewestRun(workspaceId, TestRunState.FAILED);
        mockMvc.perform(get("/api/v1/home"))
                .andExpect(jsonPath("$.projects[0].lastTestStatus").value("FAILED"));
    }

    // ---------- the gate on push and pull request ----------

    @Test
    void requiredNeedsAPassedRunOnTheExactCleanCommit() throws Exception {
        confirmTests();
        String workspaceId = readyWorkspace(owner, null);
        Path workTree = workTreeOf(workspaceId);
        postJson("/api/v1/workspaces/" + workspaceId + "/branches", "{\"name\":\"gate\"}").andExpect(status().isCreated());
        commit(workspaceId, workTree, "README.md", "one\n");

        push(workspaceId, null).andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("Run the tests for this commit first"));
        pullRequest(workspaceId, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Run the tests for this commit first"));
        startRun(workspaceId);
        push(workspaceId, null).andExpect(jsonPath("$.message").value("The tests for this commit are still running"));
        finishNewestRun(workspaceId, TestRunState.FAILED);
        push(workspaceId, null).andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("Tests failed for this commit"));
        startRun(workspaceId);
        finishNewestRun(workspaceId, TestRunState.TIMED_OUT);
        push(workspaceId, null).andExpect(jsonPath("$.message").value("Tests failed for this commit"));

        // Run with uncommitted changes: it passed, but not on this commit alone.
        Files.writeString(workTree.resolve("README.md"), "uncommitted\n");
        startRun(workspaceId);
        finishNewestRun(workspaceId, TestRunState.PASSED);
        postJson("/api/v1/workspaces/" + workspaceId + "/changes/discard", "{\"paths\":[\"README.md\"]}").andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/workspaces/{id}/test-runs", workspaceId))
                .andExpect(jsonPath("$.gate.verdict").value("DIRTY_TREE"))
                .andExpect(jsonPath("$.gate.blocked").value(true))
                .andExpect(jsonPath("$.gate.canBypass").value(true));
        push(workspaceId, null).andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("Run the tests for this commit first"));

        startRun(workspaceId);
        finishNewestRun(workspaceId, TestRunState.PASSED);
        push(workspaceId, null).andExpect(status().isOk());

        // A new commit is a new commit; a changed definition makes an old pass stale.
        commit(workspaceId, workTree, "README.md", "two\n");
        push(workspaceId, null).andExpect(status().isConflict());
        startRun(workspaceId);
        finishNewestRun(workspaceId, TestRunState.PASSED);
        putJson("/api/v1/projects/" + projectId + "/tests", "{\"commands\":[\"npm test -- --ci\"]}").andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/workspaces/{id}/test-runs", workspaceId))
                .andExpect(jsonPath("$.gate.verdict").value("STALE_DEFINITION"));
        push(workspaceId, null).andExpect(status().isConflict());
        verify(githubAppClient, never()).createPullRequest(anyString(), anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString());
    }

    @Test
    void bypassNeedsAReasonAndThePermissionWarnRecordsAndOffChecksNothing() throws Exception {
        confirmTests();
        signInAs(developer);
        String developerWorkspace = readyWorkspace(developer, "src");
        Path developerTree = workTreeOf(developerWorkspace);
        postJson("/api/v1/workspaces/" + developerWorkspace + "/branches", "{\"name\":\"dev\"}").andExpect(status().isCreated());
        commit(developerWorkspace, developerTree, "src/App.java", "class App { int x; }\n");
        push(developerWorkspace, "urgent").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Your role does not allow skipping the tests"));

        signInAs(owner);
        String ownerWorkspace = readyWorkspace(owner, null);
        Path ownerTree = workTreeOf(ownerWorkspace);
        postJson("/api/v1/workspaces/" + ownerWorkspace + "/branches", "{\"name\":\"hotfix\"}").andExpect(status().isCreated());
        commit(ownerWorkspace, ownerTree, "README.md", "hotfix\n");
        push(ownerWorkspace, "   ").andExpect(status().isConflict());
        push(ownerWorkspace, "production is down").andExpect(status().isOk());
        assertEquals(List.of("push securedev/" + owner.getGithubLogin() + "/hotfix @ " + headOf(ownerWorkspace).substring(0, 7)
                + " (NONE): production is down"), auditTargets("TEST_GATE_BYPASSED"));

        putJson("/api/v1/projects/" + projectId + "/tests/gate-mode", "{\"mode\":\"WARN\"}").andExpect(status().isOk());
        signInAs(developer);
        push(developerWorkspace, null).andExpect(status().isOk());
        assertEquals(1, auditTargets("TEST_GATE_WARNING").size());

        signInAs(owner);
        putJson("/api/v1/projects/" + projectId + "/tests/gate-mode", "{\"mode\":\"OFF\"}").andExpect(status().isOk());
        signInAs(developer);
        commit(developerWorkspace, developerTree, "src/App.java", "class App { int y; }\n");
        push(developerWorkspace, null).andExpect(status().isOk());
        assertEquals(1, auditTargets("TEST_GATE_WARNING").size(), "OFF records nothing");
    }

    // ---------- helpers ----------

    private void confirmTests() throws Exception {
        signInAs(owner);
        putJson("/api/v1/projects/" + projectId + "/tests", "{\"commands\":[\"npm test\"]}").andExpect(status().isOk());
    }

    private String readyWorkspace(UserAccount user, String sharedFolder) {
        String workspaceId = "ws-t" + UUID.randomUUID().toString().substring(0, 8);
        Path workTree = workspaceStorageLocator.workTreePathOf(workspaceId);
        workspaceGitService.cloneWorkspaceFromMirror(remote.bareRepositoryPath(), "main", REPO_OWNER + "/" + repoName,
                workspaceStorageLocator.gitLocationOf(workspaceId, workTree), sharedFolder);
        Workspace workspace = new Workspace(workspaceId,
                sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, projectId).orElseThrow(), user,
                workTree.toString());
        workspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(workspace);
        return workspaceId;
    }

    private Path workTreeOf(String workspaceId) {
        return workspaceStorageLocator.workTreePathOf(workspaceId);
    }

    private String headOf(String workspaceId) {
        var location = workspaceStorageLocator.gitLocationOf(workspaceId, workTreeOf(workspaceId));
        return workspaceGitService.getBranchHeadSha(location, workspaceGitService.getCurrentBranchName(location));
    }

    private void commit(String workspaceId, Path workTree, String path, String content) throws Exception {
        Files.writeString(workTree.resolve(path), content);
        postJson("/api/v1/workspaces/" + workspaceId + "/commits", "{\"message\":\"m\"}").andExpect(status().isCreated());
    }

    private void startRun(String workspaceId) throws Exception {
        postJson("/api/v1/workspaces/" + workspaceId + "/test-runs", "").andExpect(status().isAccepted());
    }

    /** What the (mocked) runner would do at the end of a run. */
    private void finishNewestRun(String workspaceId, TestRunState state) {
        WorkspaceTestRun run = workspaceTestRunRepository.findFirstByCompanyIdAndWorkspaceIdOrderByWorkspaceTestRunIdDesc(
                companyId, workspaceId).orElseThrow();
        run.finish(state, state == TestRunState.PASSED ? null : 1, state == TestRunState.PASSED ? 0 : 1, null, null,
                "the log", false, Instant.now());
        workspaceTestRunRepository.save(run);
    }

    private ResultActions push(String workspaceId, String bypassReason) throws Exception {
        return postJson("/api/v1/workspaces/" + workspaceId + "/push",
                bypassReason == null ? "{}" : "{\"bypassReason\":\"" + bypassReason + "\"}");
    }

    private ResultActions pullRequest(String workspaceId, String bypassReason) throws Exception {
        return postJson("/api/v1/workspaces/" + workspaceId + "/pull-requests", "{\"title\":\"t\""
                + (bypassReason == null ? "" : ",\"bypassReason\":\"" + bypassReason + "\"") + "}");
    }

    private List<String> auditTargets(String... types) {
        List<String> wanted = List.of(types);
        return auditService.listProjectAuditEvents(projectId, 200).stream()
                .filter(event -> wanted.contains(event.auditEventType()))
                .map(AuditEventResponse::auditTargetDescription).toList();
    }

    private ResultActions postJson(String url, String json) throws Exception {
        return mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions putJson(String url, String json) throws Exception {
        return mockMvc.perform(put(url).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private void signInAs(UserAccount user) {
        when(currentUserProvider.getCurrentUserAccountId()).thenReturn(user.getUserAccountId());
        when(currentUserProvider.getCurrentUserAccount()).thenReturn(user);
    }

    private static Path createTestRoot() {
        try {
            return Files.createTempDirectory("securedev-test-gate-api").toRealPath();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
