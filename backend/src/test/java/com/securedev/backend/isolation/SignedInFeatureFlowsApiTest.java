package com.securedev.backend.isolation;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.company.TestTenants;
import com.securedev.backend.email.TestEmailSender;
import com.securedev.backend.git.LocalGitTestRepository;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.githubapp.dto.GithubPullRequestResponse;
import com.securedev.backend.isolation.RealSignIn.Account;
import com.securedev.backend.isolation.RealSignIn.Browser;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.terminal.RunningWorkspaceContainer;
import com.securedev.backend.terminal.WorkspaceContainerService;
import com.securedev.backend.user.UserAccountRepository;
import com.securedev.backend.workspace.Workspace;
import com.securedev.backend.workspace.WorkspaceRepository;
import com.securedev.backend.workspace.WorkspaceStatus;
import com.securedev.backend.workspace.WorkspaceStorageLocator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Feature O5, "re-checked in O5": the A–K, I–I4 and C2 flows run end to end in a browser session from the company
 * sign-in (password + authenticator, the SDSESSION cookie and CSRF) — no stubbed current user. GitHub is a local git
 * folder and mocked API answers; containers are mocked (the real ones: the *DockerTest classes).
 */
@SpringBootTest
@AutoConfigureMockMvc
class SignedInFeatureFlowsApiTest {

    private static final Path TEST_ROOT = createTestRoot();
    private static final String REPO_OWNER = "flow-org";

    /** The real git service; "GitHub" is a local folder. */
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
    @Autowired private TestEmailSender testEmailSender;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TestTenants testTenants;
    @Autowired private CompanyContext companyContext;
    @Autowired private WorkspaceGitService workspaceGitService;
    @Autowired private WorkspaceStorageLocator workspaceStorageLocator;
    @Autowired private WorkspaceRepository workspaceRepository;
    @Autowired private SharedProjectRepository sharedProjectRepository;
    @Autowired private UserAccountRepository userAccountRepository;
    @org.springframework.beans.factory.annotation.Value("${github.webhook.secret}") private String webhookSecret;

    @MockitoBean private GithubAppClient githubAppClient;
    @MockitoBean private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;
    @MockitoBean private WorkspaceContainerService workspaceContainerService;
    /** The project's mirror is the local "GitHub" repository itself. */
    @MockitoBean private com.securedev.backend.git.RepositoryMirrorService repositoryMirrorService;

    @AfterAll
    static void removeTestRoot() throws IOException {
        FileSystemUtils.deleteRecursively(TEST_ROOT);
    }

    @Test
    void everyFeatureWorksInASessionFromTheCompanySignIn() throws Exception {
        // O2 / A: sign up, then sign in with password + authenticator; the session is the only credential from here.
        RealSignIn realSignIn = new RealSignIn(mockMvc, testEmailSender);
        Account account = realSignIn.signUpCompany("Flows " + UUID.randomUUID().toString().substring(0, 6));
        Browser owner = realSignIn.signIn(account);
        String me = body(owner.send(get("/api/v1/users/me"), 200));
        Long ownerId = ((Number) JsonPath.read(me, "$.userAccountId")).longValue();
        Long companyId = jdbcTemplate.queryForObject("SELECT company_id FROM companies WHERE slug = ?", Long.class, account.slug());
        // The sign-up browser's session and this one.
        assertEquals(2, JsonPath.<List<?>>read(body(owner.send(get("/api/v1/me/sessions"), 200)), "$").size());

        // GitHub identity link and the company's GitHub App installation (their own flows need github.com).
        String githubLogin = "flow-" + UUID.randomUUID().toString().substring(0, 6);
        jdbcTemplate.update("UPDATE user_accounts SET github_login = ?, github_user_id = ? WHERE user_account_id = ?",
                githubLogin, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), ownerId);
        long installationId = ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE);
        testTenants.linkGithubInstallation(companyId, installationId);
        String repoName = "repo-" + UUID.randomUUID().toString().substring(0, 6);
        when(githubAppClient.findRepositoryInstallationId(REPO_OWNER, repoName)).thenReturn(Optional.of(installationId));
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString())).thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        when(githubAppInstallationTokenProvider.getPullRequestAccessToken(any(), anyString())).thenReturn("test-token");
        LocalGitTestRepository remote = new LocalGitTestRepository(TEST_ROOT.resolve("remote"), REPO_OWNER + "/" + repoName,
                TEST_ROOT.resolve("author-" + repoName));
        remote.pushFile("src/App.java", "class App {}\n");

        when(repositoryMirrorService.findRepositoryMirrorPath(any())).thenReturn(Optional.of(remote.bareRepositoryPath()));
        when(repositoryMirrorService.hasRegularRootFileAtBranch(any(), anyString(), anyString())).thenReturn(true);

        // B / D: connect the repository (installation token), add a member with a folder.
        Long projectId = idOf(owner.postJson("/api/v1/projects", "{\"githubRepoOwner\":\"" + REPO_OWNER
                + "\",\"githubRepoName\":\"" + repoName + "\"}", 201), "$.sharedProjectId");
        Long memberId = testTenants.user(companyId, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "flow-dev-" + UUID.randomUUID().toString().substring(0, 6), null).getUserAccountId();
        owner.postJson("/api/v1/projects/" + projectId + "/members", "{\"userAccountId\":" + memberId
                + ",\"sharedFolderPath\":\"src\"}", 201);
        owner.send(get("/api/v1/projects/" + projectId + "/overview"), 200);

        // C: the owner's workspace (cloned as preparation would), explorer, read, save with If-Match.
        String workspaceId = "ws-flow" + UUID.randomUUID().toString().substring(0, 8);
        Path workTree = readyWorkspace(companyId, projectId, ownerId, workspaceId, REPO_OWNER + "/" + repoName, remote);
        String ws = "/api/v1/workspaces/" + workspaceId;
        owner.send(get(ws), 200);
        owner.send(get(ws + "/files").param("path", "src"), 200);
        String etag = owner.send(get(ws + "/files/content").param("path", "src/App.java"), 200).getResponse().getHeader("ETag");
        // K: a save with the opened version; a second save with the same (now stale) version is a conflict.
        owner.send(put(ws + "/files/content").param("path", "src/App.java").header("If-Match", etag)
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"class App { int saved; }\\n\"}"), 200);
        owner.send(put(ws + "/files/content").param("path", "src/App.java").header("If-Match", etag)
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"class App { int lost; }\\n\"}"), 409);

        // C2: create, rename, delete; setup log and "run setup again" (nothing to run).
        owner.send(post(ws + "/files/content").param("path", "src/New.java").contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"class New {}\\n\"}"), 201);
        owner.send(post(ws + "/files/rename").param("from", "src/New.java").param("to", "src/Renamed.java"), 200);
        owner.send(post(ws + "/files/folders").param("path", "src/tmp"), 201);
        owner.send(delete(ws + "/files").param("path", "src/tmp"), 200);
        owner.send(get(ws + "/setup-log"), 200);
        owner.send(post(ws + "/setup-runs"), 409);

        // F: the changes list, branch, commit, push, pull request.
        String changes = body(owner.send(get(ws + "/changes"), 200));
        assertEquals(List.of("src/App.java", "src/Renamed.java"), JsonPath.<List<String>>read(changes, "$[*].path"));
        owner.postJson(ws + "/branches", "{\"name\":\"flow\"}", 201);
        owner.postJson(ws + "/commits", "{\"message\":\"Flow\"}", 201);
        owner.postJson(ws + "/push", "{}", 200);
        String branch = "securedev/" + githubLogin + "/flow";
        assertTrue(LocalGitTestRepository.runGit(remote.bareRepositoryPath(), "branch", "--list", branch).contains("flow"));
        when(githubAppClient.createPullRequest(eq(REPO_OWNER), eq(repoName), eq(branch), eq("main"), anyString(), anyString(),
                anyString())).thenReturn(new GithubPullRequestResponse(1, "https://github.com/" + REPO_OWNER + "/pull/1"));
        owner.postJson(ws + "/pull-requests", "{\"title\":\"Flow\"}", 201);

        // H: anti-leak settings and policy, a browser security event, the audit log of all of the above.
        owner.send(put("/api/v1/projects/" + projectId + "/anti-leak-settings").contentType(MediaType.APPLICATION_JSON)
                .content("{\"copyLineLimit\":3,\"watermarkEnabled\":true}"), 200);
        assertEquals(3, (int) JsonPath.read(body(owner.send(get(ws + "/anti-leak-policy"), 200)), "$.copyLineLimit"));
        owner.postJson(ws + "/security-events", "{\"type\":\"COPY_BLOCKED\",\"count\":1}", 202);
        List<String> audited = JsonPath.read(body(owner.send(get("/api/v1/projects/" + projectId + "/audit-events"), 200)),
                "$[*].auditEventType");
        for (String type : List.of("FILE_SAVED", "WORKSPACE_FILE_RENAMED", "COMMIT_CREATED", "BRANCH_PUSHED", "PULL_REQUEST_OPENED",
                "ANTI_LEAK_SETTINGS_CHANGED", "BROWSER_SECURITY_EVENT")) {
            assertTrue(audited.contains(type), type + " in " + audited);
        }

        // I: a terminal ticket for the owner's own workspace (the container is mocked).
        when(workspaceContainerService.ensureTerminalContainerRunning(ownerId, workspaceId))
                .thenReturn(new RunningWorkspaceContainer(workspaceId, "c-flow", projectId));
        owner.send(post(ws + "/terminal-sessions"), 201);
        owner.send(get("/api/v1/projects/" + projectId + "/toolchains"), 200);
        owner.send(get("/api/v1/projects/" + projectId + "/build-files"), 200);
        // I2: the package request log.  I3: services.  I4: the preview switch and list.
        owner.send(get("/api/v1/projects/" + projectId + "/package-requests"), 200);
        owner.send(put("/api/v1/projects/" + projectId + "/services").contentType(MediaType.APPLICATION_JSON)
                .content("{\"services\":[{\"name\":\"redis:7\"}],\"setup\":[]}"), 200);
        owner.send(put("/api/v1/projects/" + projectId + "/preview-settings").contentType(MediaType.APPLICATION_JSON)
                .content("{\"previewEnabled\":true}"), 200);
        owner.send(get(ws + "/previews"), 200);

        // M: a project-channel message (was K's announcement); K: the update check; G: a signed webhook is processed.
        owner.postJson("/api/v1/messages", "{\"level\":\"INFO\",\"audience\":\"PROJECT\",\"projectId\":" + projectId
                + ",\"subject\":\"Flow\",\"body\":\"Done\"}", 201);
        owner.send(get("/api/v1/projects/" + projectId + "/channel"), 200);
        owner.send(get("/api/v1/me/notifications"), 200);
        owner.send(get(ws + "/sync-status"), 200);
        remote.pushFile("src/FromMain.java", "class FromMain {}\n");
        owner.send(post(ws + "/update-from-default-branch"), 200);
        assertTrue(Files.exists(workTree.resolve("src/FromMain.java")), "main's new file arrived");
        byte[] push = ("{\"ref\":\"refs/heads/main\",\"before\":\"" + "1".repeat(40) + "\",\"after\":\"" + "2".repeat(40)
                + "\",\"repository\":{\"full_name\":\"" + REPO_OWNER + "/" + repoName + "\",\"default_branch\":\"main\"},"
                + "\"installation\":{\"id\":" + installationId + "}}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String deliveryId = UUID.randomUUID().toString();
        mockMvc.perform(post("/api/v1/github/webhooks").contentType(MediaType.APPLICATION_JSON).content(push)
                        .header("X-GitHub-Event", "push").header("X-GitHub-Delivery", deliveryId)
                        .header("X-Hub-Signature-256", signatureOf(push)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isAccepted());
        processedStatusOf(deliveryId);
        assertEquals(List.of(String.valueOf(installationId)), jdbcTemplate.queryForList("SELECT CONCAT(installation_id, "
                + "CASE WHEN status = 'FAILED' OR outcome_reason LIKE 'installation not linked%' THEN ' refused' ELSE '' END) "
                + "FROM github_webhook_deliveries WHERE delivery_id = ?", String.class, deliveryId),
                "the push reached this company's project");

        // Sign out: the same browser is refused from now on.
        owner.send(post("/api/v1/auth/logout"), 204);
        owner.send(get(ws), 401);
        assertTrue(Files.readString(workTree.resolve("src/App.java")).contains("saved"));
    }

    private String processedStatusOf(String deliveryId) throws InterruptedException {
        for (int attempt = 0; attempt < 200; attempt++) {
            String deliveryStatus = jdbcTemplate.queryForObject("SELECT status FROM github_webhook_deliveries WHERE "
                    + "delivery_id = ?", String.class, deliveryId);
            if (!"RECEIVED".equals(deliveryStatus)) {
                return deliveryStatus;
            }
            Thread.sleep(25);
        }
        return "RECEIVED";
    }

    /** GitHub's sha256=HMAC of the raw body with the webhook secret (never printed). */
    private String signatureOf(byte[] body) throws Exception {
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(webhookSecret.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "HmacSHA256"));
        return "sha256=" + java.util.HexFormat.of().formatHex(mac.doFinal(body));
    }

    private Path readyWorkspace(Long companyId, Long projectId, Long ownerId, String workspaceId, String repoFullName,
                                LocalGitTestRepository remote) {
        return companyContext.callAs(companyId, () -> {
            Path workTree = workspaceStorageLocator.workTreePathOf(workspaceId);
            workspaceGitService.cloneWorkspaceFromMirror(remote.bareRepositoryPath(), "main", repoFullName,
                    workspaceStorageLocator.gitLocationOf(workspaceId, workTree), null);
            Workspace workspace = new Workspace(workspaceId,
                    sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, projectId).orElseThrow(),
                    userAccountRepository.findByCompanyIdAndUserAccountId(companyId, ownerId).orElseThrow(),
                    workTree.toString());
            workspace.setStatus(WorkspaceStatus.READY);
            workspaceRepository.save(workspace);
            return workTree;
        });
    }

    private static String body(org.springframework.test.web.servlet.MvcResult result) throws Exception {
        return result.getResponse().getContentAsString();
    }

    private static Long idOf(org.springframework.test.web.servlet.MvcResult result, String path) throws Exception {
        return ((Number) JsonPath.read(body(result), path)).longValue();
    }

    private static Path createTestRoot() {
        try {
            return Files.createTempDirectory("securedev-o5-flows").toRealPath();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
