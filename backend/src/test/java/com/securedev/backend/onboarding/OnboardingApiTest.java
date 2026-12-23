package com.securedev.backend.onboarding;

import com.securedev.backend.audit.AuditEvent;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.auth.SignInMethod;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.company.TestTenants;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.githubapp.GithubInstallation;
import com.securedev.backend.githubapp.dto.GithubAccessibleRepository;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.user.UserAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature O4: the onboarding gate (server side), choosing repositories and the invite step. Connecting GitHub itself
 * is GithubConnectApiTest. Real sign-in sessions; GitHub is mocked.
 */
@SpringBootTest
@AutoConfigureMockMvc
class OnboardingApiTest {

    private static final String DONE_PAGE = "http://localhost:5173/onboarding/github/done?result=";

    @Autowired private MockMvc mockMvc;
    @Autowired private TestTenants testTenants;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserSessionService userSessionService;

    @MockitoBean private GithubAppClient githubAppClient;
    @MockitoBean private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private Long companyId;
    private UserAccount owner;
    private UserAccount member;
    private long installationId;
    private String suffix;

    @BeforeEach
    void freshCompany() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        companyId = testTenants.newCompanyId();
        owner = testTenants.owner(companyId, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE),
                "ob-owner-" + suffix, "Owner " + suffix);
        jdbcTemplate.update("UPDATE user_accounts SET company_role = 'OWNER' WHERE user_account_id = ?",
                owner.getUserAccountId());
        member = testTenants.user(companyId, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE),
                "ob-member-" + suffix, null);
        installationId = ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE);
        when(githubAppClient.listInstallationRepositories(installationId)).thenReturn(List.of(
                new GithubAccessibleRepository("acme-" + suffix, "shop", "main", true),
                new GithubAccessibleRepository("acme-" + suffix, "docs", "trunk", false)));
    }

    @Test
    void aNewCompanyIsGatedUntilGithubIsConnectedAndARepositoryChosen() throws Exception {
        MockHttpSession ownerSession = sessionOf(owner);
        mockMvc.perform(get("/api/v1/me").session(ownerSession)).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.displayName").value("Owner " + suffix))
                .andExpect(jsonPath("$.company.companyId").value(companyId))
                .andExpect(jsonPath("$.role").value("OWNER"))
                .andExpect(jsonPath("$.roleName").value("Owner"))
                .andExpect(jsonPath("$.permissions", org.hamcrest.Matchers.hasItems("github.manage", "projects.create",
                        "members.invite")))
                .andExpect(jsonPath("$.onboarding.githubConnected").value(false))
                .andExpect(jsonPath("$.onboarding.projectCount").value(0))
                .andExpect(jsonPath("$.onboarding.nextStep").value("CONNECT_GITHUB"));
        expectGated(ownerSession);
        mockMvc.perform(get("/api/v1/me/sessions").session(ownerSession)).andExpect(status().isOk());

        linkThroughTheCallback(ownerSession);
        mockMvc.perform(get("/api/v1/me").session(ownerSession))
                .andExpect(jsonPath("$.onboarding.githubConnected").value(true))
                .andExpect(jsonPath("$.onboarding.nextStep").value("CHOOSE_REPOSITORIES"));
        expectGated(ownerSession);

        mockMvc.perform(get("/api/v1/onboarding/repositories").session(ownerSession)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].name").value("docs"))
                .andExpect(jsonPath("$[1].defaultBranch").value("trunk"))
                .andExpect(jsonPath("$[1].connected").value(false));
        mockMvc.perform(post("/api/v1/onboarding/repositories").session(ownerSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repositories\":[{\"owner\":\"acme-" + suffix + "\",\"name\":\"docs\"}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$[0].githubRepoFullName").value("acme-" + suffix + "/docs"))
                .andExpect(jsonPath("$[0].defaultBranchName").value("trunk"));
        SharedProject project = testTenants.allRows(SharedProject.class).stream()
                .filter(row -> row.getCompanyId().equals(companyId)).findFirst().orElseThrow();
        assertEquals(installationId, project.getGithubAppInstallationId());
        verify(githubAppClient, never()).getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString());

        // Owner alone in the company: the invite step is offered once; "do this later" is kept on the server.
        mockMvc.perform(get("/api/v1/me").session(ownerSession))
                .andExpect(jsonPath("$.onboarding.projectCount").value(1))
                .andExpect(jsonPath("$.onboarding.nextStep").value("DONE")); // the member already exists
        jdbcTemplate.update("DELETE FROM user_accounts WHERE user_account_id = ?", member.getUserAccountId());
        mockMvc.perform(get("/api/v1/me").session(ownerSession))
                .andExpect(jsonPath("$.onboarding.nextStep").value("INVITE_TEAM"));
        mockMvc.perform(get("/api/v1/projects").session(ownerSession)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(post("/api/v1/onboarding/invite/skip").session(ownerSession))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/me").session(ownerSession))
                .andExpect(jsonPath("$.onboarding.nextStep").value("DONE"));
        assertEquals(1, auditsOf(AuditEventType.ONBOARDING_INVITE_SKIPPED).size());
    }

    @Test
    void membersNeverGetTheGithubStepsAndAreGatedToo() throws Exception {
        MockHttpSession memberSession = sessionOf(member);
        mockMvc.perform(get("/api/v1/me").session(memberSession)).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("DEVELOPER"))
                .andExpect(jsonPath("$.permissions", org.hamcrest.Matchers.contains("project.code.write")))
                .andExpect(jsonPath("$.onboarding.nextStep").value("CONNECT_GITHUB"));
        expectGated(memberSession);
        mockMvc.perform(post("/api/v1/onboarding/github/connect").session(memberSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/onboarding/github/connect").session(memberSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/onboarding/repositories").session(memberSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/onboarding/invite/skip").session(memberSession))
                .andExpect(status().isForbidden());

        MockHttpSession ownerSession = sessionOf(owner);
        linkThroughTheCallback(ownerSession);
        chooseShop(ownerSession);
        mockMvc.perform(get("/api/v1/me").session(memberSession))
                .andExpect(jsonPath("$.onboarding.nextStep").value("DONE"));
        mockMvc.perform(get("/api/v1/projects").session(memberSession)).andExpect(status().isOk());
    }

    @Test
    void notSignedInStaysA401AndIsNotTurnedIntoTheGate() throws Exception {
        mockMvc.perform(get("/api/v1/projects")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void theLegacyConnectRouteCannotUseAnotherCompanysInstallation() throws Exception {
        Long otherCompanyId = testTenants.newCompanyId();
        testTenants.linkGithubInstallation(otherCompanyId, installationId);
        MockHttpSession ownerSession = sessionOf(owner);
        // The legacy "connect a repository" route cannot use another company's installation (even once this company
        // has its own).
        testTenants.linkGithubInstallation(companyId, installationId + 1);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString()))
                .thenReturn(Optional.of(installationId));
        mockMvc.perform(post("/api/v1/projects").session(ownerSession).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"acme\",\"githubRepoName\":\"shop\"}"))
                .andExpect(status().isBadRequest());
        assertEquals(0, projectCount());
    }

    @Test
    void onlyRepositoriesOfTheCompanysOwnInstallationBecomeProjects() throws Exception {
        MockHttpSession ownerSession = sessionOf(owner);
        linkThroughTheCallback(ownerSession);
        String elsewhere = "{\"repositories\":[{\"owner\":\"someone-else\",\"name\":\"shop\"}]}";
        mockMvc.perform(post("/api/v1/onboarding/repositories").session(ownerSession)
                        .contentType(MediaType.APPLICATION_JSON).content(elsewhere))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/onboarding/repositories").session(ownerSession)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"repositories\":[]}"))
                .andExpect(status().isBadRequest());
        assertEquals(0, projectCount());

        chooseShop(ownerSession);
        chooseShop(ownerSession); // choosing it again does not make a second project
        assertEquals(1, projectCount());
        mockMvc.perform(get("/api/v1/onboarding/repositories").session(ownerSession))
                .andExpect(jsonPath("$[0].connected").value(true));
        assertEquals(1, auditsOf(AuditEventType.PROJECT_CONNECTED).size());
    }

    // ---------- helpers ----------

    private MockHttpSession sessionOf(UserAccount userAccount) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        userSessionService.start(userAccount, SignInMethod.PASSWORD, request);
        return (MockHttpSession) request.getSession(false);
    }

    private void expectGated(MockHttpSession session) throws Exception {
        for (String path : new String[] {"/api/v1/projects", "/api/v1/workspaces/x", "/api/v1/me/notifications",
                "/api/v1/me/notifications/unread-count", "/api/v1/projects/1/members", "/api/v1/workspaces/x/files"}) {
            mockMvc.perform(get(path).session(session)).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("ONBOARDING_INCOMPLETE"));
        }
        mockMvc.perform(post("/api/v1/workspaces").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sharedProjectId\":1}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("ONBOARDING_INCOMPLETE"));
    }

    /** Connecting itself is covered by GithubConnectApiTest; here the installation is simply linked. */
    private void linkThroughTheCallback(MockHttpSession ownerSession) {
        testTenants.linkGithubInstallation(companyId, installationId);
    }

    private void chooseShop(MockHttpSession ownerSession) throws Exception {
        mockMvc.perform(post("/api/v1/onboarding/repositories").session(ownerSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repositories\":[{\"owner\":\"ACME-" + suffix + "\",\"name\":\"shop\"}]}"))
                .andExpect(status().isCreated());
    }

    private Optional<GithubInstallation> installationRow() {
        return testTenants.allRows(GithubInstallation.class).stream()
                .filter(row -> row.getGithubInstallationId().equals(installationId)).findFirst();
    }

    private long projectCount() {
        return testTenants.allRows(SharedProject.class).stream().filter(row -> row.getCompanyId().equals(companyId))
                .count();
    }

    private List<AuditEvent> auditsOf(AuditEventType auditEventType) {
        return testTenants.allRows(AuditEvent.class).stream()
                .filter(audit -> companyId.equals(audit.getCompanyId()) && audit.getAuditEventType() == auditEventType)
                .toList();
    }
}
