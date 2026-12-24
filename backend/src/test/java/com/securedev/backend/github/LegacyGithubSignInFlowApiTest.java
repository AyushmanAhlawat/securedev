package com.securedev.backend.github;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.company.TestTenants;
import com.securedev.backend.git.LocalGitTestRepository;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.github.dto.GithubUserProfile;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.UserAccount;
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
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature O1 regression for A–E: until O2 replaces it, GitHub sign-in keeps working for accounts that V3 marked
 * INVITED, with the real session (no mocked current user) carrying the company. One owner and one folder member go
 * through today's whole flow: sign-in → me → project → member with a folder → workspace open → list / read / save →
 * changes → branch → commit (a local bare repository stands in for GitHub).
 */
@SpringBootTest(properties = "securedev.auth.legacy-github-signin=true")
@AutoConfigureMockMvc
class LegacyGithubSignInFlowApiTest {

    private static final Path TEST_ROOT = createTestRoot();
    private static final String SUFFIX = UUID.randomUUID().toString().substring(0, 8);
    private static final String REPO_OWNER = "o1-org";
    private static final String REPO_NAME = "o1-repo-" + SUFFIX;

    @TestConfiguration
    static class LocalRemoteGitConfiguration {
        @Bean
        @Primary
        WorkspaceGitService localRemoteWorkspaceGitService() {
            return LocalGitTestRepository.workspaceGitServiceForRemote(
                    TEST_ROOT.resolve("remote").toUri().toString().replaceAll("/?$", "/"));
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private TestTenants testTenants;
    @Autowired private CompanyContext companyContext;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private WorkspaceGitService workspaceGitService;
    @Autowired private WorkspaceStorageLocator workspaceStorageLocator;
    @Autowired private WorkspaceRepository workspaceRepository;
    @Autowired private SharedProjectRepository sharedProjectRepository;

    @MockitoBean private GithubOAuthService githubOAuthService;
    @MockitoBean private GithubAppClient githubAppClient;
    @MockitoBean private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private static Path createTestRoot() {
        try {
            return Files.createTempDirectory("securedev-legacy-signin-test").toRealPath();
        } catch (IOException ioException) {
            throw new IllegalStateException(ioException);
        }
    }

    @AfterAll
    static void deleteTestRoot() throws IOException {
        FileSystemUtils.deleteRecursively(TEST_ROOT);
    }

    @Test
    void invitedGithubUsersStillWorkThroughTodaysWholeFlow() throws Exception {
        // Like the live data after V3: one company, two GitHub-linked accounts, both INVITED.
        Long companyId = testTenants.newCompanyId();
        UserAccount owner = testTenants.owner(companyId, 7_100_001L, "o1-owner-" + SUFFIX, "Owner");
        UserAccount member = testTenants.user(companyId, 7_100_002L, "o1-member-" + SUFFIX, null);
        jdbcTemplate.update("UPDATE user_accounts SET user_status = 'INVITED' WHERE company_id = ?", companyId);
        githubAnswersFor(owner, "owner-code");
        githubAnswersFor(member, "member-code");
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString()))
                .thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("fake");

        // Owner: sign-in, who am I, connect the project, share "src" with the member.
        MockHttpSession ownerSession = signIn("owner-code");
        mockMvc.perform(get("/api/v1/users/me").session(ownerSession))
                .andExpect(status().isOk()).andExpect(jsonPath("$.githubLogin").value(owner.getGithubLogin()));
        String connected = mockMvc.perform(post("/api/v1/projects").session(ownerSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"" + REPO_OWNER + "\",\"githubRepoName\":\"" + REPO_NAME + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        Long projectId = ((Number) JsonPath.read(connected, "$.sharedProjectId")).longValue();
        mockMvc.perform(post("/api/v1/projects/{id}/members", projectId).session(ownerSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubLogin\":\"" + member.getGithubLogin() + "\",\"sharedFolderPath\":\"src\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(get("/api/v1/projects/{id}/members", projectId).session(ownerSession))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));

        // The repository and READY workspaces, as a finished preparation leaves them.
        LocalGitTestRepository remote = new LocalGitTestRepository(TEST_ROOT.resolve("remote"),
                REPO_OWNER + "/" + REPO_NAME, TEST_ROOT.resolve("author"));
        remote.pushFile("src/App.java", "class App {}\n");
        remote.pushFile("README.md", "root only\n");
        String memberWorkspaceId = "ws-m" + SUFFIX;
        companyContext.runAs(companyId, () -> readyWorkspace(remote, projectId, memberWorkspaceId, member, "src"));

        // Member: sign-in, projects list, open the workspace, files, save, changes, branch, commit.
        MockHttpSession memberSession = signIn("member-code");
        mockMvc.perform(get("/api/v1/projects").session(memberSession))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].sharedProjectId").value(projectId));
        mockMvc.perform(post("/api/v1/workspaces").session(memberSession)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"sharedProjectId\":" + projectId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.workspaceId").value(memberWorkspaceId))
                .andExpect(jsonPath("$.status").value("READY"));
        mockMvc.perform(get("/api/v1/workspaces/{id}/files", memberWorkspaceId).param("path", "src")
                        .session(memberSession))
                .andExpect(status().isOk());
        String etag = mockMvc.perform(get("/api/v1/workspaces/{id}/files/content", memberWorkspaceId)
                        .param("path", "src/App.java").session(memberSession))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").value("class App {}\n"))
                .andReturn().getResponse().getHeader("ETag");
        mockMvc.perform(get("/api/v1/workspaces/{id}/files/content", memberWorkspaceId)
                        .param("path", "README.md").session(memberSession))
                .andExpect(status().isForbidden()); // outside the member's folder: still refused
        mockMvc.perform(put("/api/v1/workspaces/{id}/files/content", memberWorkspaceId).param("path", "src/App.java")
                        .header("If-Match", etag).session(memberSession)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"class App { int o1; }\\n\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/workspaces/{id}/changes", memberWorkspaceId).session(memberSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$..path").value(org.hamcrest.Matchers.hasItem("src/App.java")));
        mockMvc.perform(post("/api/v1/workspaces/{id}/branches", memberWorkspaceId).session(memberSession)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"o1-check\"}"))
                .andExpect(status().is2xxSuccessful());
        mockMvc.perform(post("/api/v1/workspaces/{id}/commits", memberWorkspaceId).session(memberSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"O1 check\",\"paths\":[\"src/App.java\"]}"))
                .andExpect(status().is2xxSuccessful());
        mockMvc.perform(get("/api/v1/workspaces/{id}/changes", memberWorkspaceId).session(memberSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$..path").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("src/App.java"))));

        // Signing in did not change the status (O2's invite link sets the password and makes them ACTIVE).
        assertEquals(List.of("INVITED", "INVITED"), jdbcTemplate.queryForList(
                "SELECT user_status FROM user_accounts WHERE company_id = ? ORDER BY user_account_id", String.class,
                companyId));
    }

    @Test
    void aGithubAccountWithoutAnAccountIsRefusedAndGetsNoSession() throws Exception {
        when(githubOAuthService.fetchSignedInUserProfile("stranger-code"))
                .thenReturn(new GithubUserProfile(7_199_999L, "o1-stranger-" + SUFFIX, null));

        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(get("/api/v1/github/callback").param("code", "stranger-code").session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/users/me").session(session)).andExpect(status().isUnauthorized());
    }

    private void githubAnswersFor(UserAccount userAccount, String code) {
        when(githubOAuthService.fetchSignedInUserProfile(code)).thenReturn(new GithubUserProfile(
                userAccount.getGithubUserId(), userAccount.getGithubLogin(), userAccount.getDisplayName()));
    }

    /** Sign-in hands out a new session (no fixation): the test continues with that one. */
    private MockHttpSession signIn(String code) throws Exception {
        MockHttpSession session = (MockHttpSession) mockMvc.perform(get("/api/v1/github/callback").param("code", code)
                        .session(new MockHttpSession()))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        assertTrue(session.getAttribute("securedev.companyId") instanceof Long, "the session holds the company");
        assertTrue(session.getAttribute("securedev.userSessionId") instanceof String,
                "a legacy sign-in is a server-side session (SDSESSION) like a password sign-in");
        return session;
    }

    private void readyWorkspace(LocalGitTestRepository remote, Long projectId, String workspaceId,
                                UserAccount workspaceUser, String sharedFolderPath) {
        Path workTree = workspaceStorageLocator.workTreePathOf(workspaceId);
        workspaceGitService.cloneWorkspaceFromMirror(remote.bareRepositoryPath(), "main", REPO_OWNER + "/" + REPO_NAME,
                workspaceStorageLocator.gitLocationOf(workspaceId, workTree), sharedFolderPath);
        Workspace workspace = new Workspace(workspaceId, sharedProjectRepository.findByCompanyIdAndSharedProjectId(
                workspaceUser.getCompanyId(), projectId).orElseThrow(), workspaceUser, workTree.toString());
        workspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(workspace);
    }
}
