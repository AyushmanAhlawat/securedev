package com.securedev.backend.project;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccountService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ProjectSharingApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private SharedProjectRepository sharedProjectRepository;

    /** Fake "who is signed in" so tests never need GitHub or cookies. */
    @MockitoBean
    private CurrentUserProvider currentUserProvider;


    /** Fake GitHub App: tests never call GitHub. */
    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private Long ownerUserAccountId;
    private Long internUserAccountId;
    private Long strangerUserAccountId;

    @BeforeEach
    void createTestUsers() {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        ownerUserAccountId = testTenants.owner(companyId, 9001L, "test-owner", "Test Owner").getUserAccountId();
        internUserAccountId = testTenants.user(companyId, 9002L, "test-intern", null).getUserAccountId();
        strangerUserAccountId = testTenants.user(companyId, 9003L, "test-stranger", null).getUserAccountId();

        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString()))
                .thenReturn("admin");
    }

    // ---------- helpers ----------

    private void signInAs(Long userAccountId) {
        when(currentUserProvider.getCurrentUserAccountId()).thenReturn(userAccountId);
    }

    private void signOut() {
        when(currentUserProvider.getCurrentUserAccountId())
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Not signed in"));
    }

    /** Owner connects a repo; returns its sharedProjectId. */
    private Long connectTestProject() throws Exception {
        signInAs(ownerUserAccountId);
        String responseBody = mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"githubRepoOwner":"test-owner","githubRepoName":"demo-repo","defaultBranchName":"main"}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(responseBody, "$.sharedProjectId")).longValue();
    }

    /** Owner invites the intern to "/src/"; returns the new projectMemberId. */
    private Long inviteInternToSrc(Long sharedProjectId) throws Exception {
        signInAs(ownerUserAccountId);
        String responseBody = mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"githubLogin":"test-intern","sharedFolderPath":"/src/"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sharedFolderPath").value("src"))
                .andExpect(jsonPath("$.projectMemberRole").value("MEMBER"))
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(responseBody, "$.projectMemberId")).longValue();
    }

    // ---------- tests ----------

    @Test
    void notSignedInGets401() throws Exception {
        signOut();
        mockMvc.perform(get("/api/v1/projects"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ownerConnectsRepoAndDuplicateIsRejected() throws Exception {
        connectTestProject();
        mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"githubRepoOwner":"TEST-OWNER","githubRepoName":"demo-repo"}
                                """))
                .andExpect(status().isConflict());
    }

    @Test
    void strangerCannotSeeProjectOrMembers() throws Exception {
        Long sharedProjectId = connectTestProject();
        signInAs(strangerUserAccountId);
        mockMvc.perform(get("/api/v1/projects/{id}", sharedProjectId))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/projects/{id}/members", sharedProjectId))
                .andExpect(status().isNotFound());
    }

    @Test
    void ownerInvitesToFolderAndDuplicateOrBadPathIsRejected() throws Exception {
        Long sharedProjectId = connectTestProject();
        inviteInternToSrc(sharedProjectId);

        mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"githubLogin":"test-intern","sharedFolderPath":"src"}
                                """))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"githubLogin":"test-stranger","sharedFolderPath":"../etc"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void memberSeesOwnScopeButCannotManageMembers() throws Exception {
        Long sharedProjectId = connectTestProject();
        inviteInternToSrc(sharedProjectId);

        signInAs(internUserAccountId);
        mockMvc.perform(get("/api/v1/projects"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].myProjectMemberRole").value("MEMBER"))
                .andExpect(jsonPath("$[0].mySharedFolderPath").value("src"));

        mockMvc.perform(get("/api/v1/projects/{id}/members", sharedProjectId))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"githubLogin":"test-stranger"}
                                """))
                .andExpect(status().isForbidden());
    }

    @Test
    void ownerRemovesMemberAndMemberLosesAccess() throws Exception {
        Long sharedProjectId = connectTestProject();
        Long internProjectMemberId = inviteInternToSrc(sharedProjectId);

        signInAs(ownerUserAccountId);
        mockMvc.perform(delete("/api/v1/projects/{id}/members/{memberId}", sharedProjectId, internProjectMemberId))
                .andExpect(status().isNoContent());

        signInAs(internUserAccountId);
        mockMvc.perform(get("/api/v1/projects"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void ownerCannotRemoveThemself() throws Exception {
        Long sharedProjectId = connectTestProject();

        String membersJson = mockMvc.perform(get("/api/v1/projects/{id}/members", sharedProjectId))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Number> ownerProjectMemberIds = JsonPath.read(membersJson, "$[?(@.projectMemberRole=='OWNER')].projectMemberId");

        mockMvc.perform(delete("/api/v1/projects/{id}/members/{memberId}",
                        sharedProjectId, ownerProjectMemberIds.get(0).longValue()))
                .andExpect(status().isBadRequest());
    }

    // ---------- Feature D: GitHub App checks on connect ----------

    private static final String CONNECT_DEMO_REPO_JSON = """
            {"githubRepoOwner":"test-owner","githubRepoName":"demo-repo","defaultBranchName":"main"}
            """;

    @Test
    void connectIsRejectedWhenGithubAppIsNotInstalled() throws Exception {
        when(githubAppClient.findRepositoryInstallationId("test-owner", "demo-repo")).thenReturn(Optional.empty());
        signInAs(ownerUserAccountId);
        mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CONNECT_DEMO_REPO_JSON))
                .andExpect(status().isBadRequest());
    }

    @Test
    void connectIsForbiddenWhenCallerIsNotRepoAdmin() throws Exception {
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString()))
                .thenReturn("write");
        signInAs(ownerUserAccountId);
        mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CONNECT_DEMO_REPO_JSON))
                .andExpect(status().isForbidden());
    }

    @Test
    void connectSavesInstallationIdWhenInstalledAndAdmin() throws Exception {
        when(githubAppClient.findRepositoryInstallationId("test-owner", "demo-repo")).thenReturn(Optional.of(4242L));
        testTenants.linkGithubInstallation(companyId, 4242L);
        signInAs(ownerUserAccountId);
        String responseBody = mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CONNECT_DEMO_REPO_JSON))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.myProjectMemberRole").value("OWNER"))
                .andReturn().getResponse().getContentAsString();
        Long sharedProjectId = ((Number) JsonPath.read(responseBody, "$.sharedProjectId")).longValue();

        SharedProject savedSharedProject = sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow();
        assertEquals(4242L, savedSharedProject.getGithubAppInstallationId());
    }
}
