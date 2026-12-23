package com.securedev.backend.githubsettings;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.auth.SignInMethod;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.company.TestTenants;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.githubapp.dto.GithubAccessibleRepository;
import com.securedev.backend.project.ProjectMember;
import com.securedev.backend.project.ProjectMemberRepository;
import com.securedev.backend.project.ProjectMemberRole;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.UserAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.ResourceAccessException;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Settings → GitHub (github.manage): installations, repositories as GitHub lists them now, and Check again, which
 * disables projects whose repository the App lost and re-enables those it got back; alerts link here (Home-G1).
 */
@SpringBootTest
@AutoConfigureMockMvc
class GithubSettingsApiTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private TestTenants testTenants;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserSessionService userSessionService;
    @Autowired private SharedProjectRepository sharedProjectRepository;
    @Autowired private ProjectMemberRepository projectMemberRepository;
    @MockitoBean private GithubAppClient githubAppClient;
    @MockitoBean private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private Long companyId;
    private String owner;
    private long installationId;
    private UserAccount ownerAccount;
    private UserAccount developer;
    private SharedProject payflow;
    private SharedProject docs;
    private SharedProject legacy;

    @BeforeEach
    void companyWithThreeProjects() {
        owner = "acme-" + UUID.randomUUID().toString().substring(0, 8);
        companyId = testTenants.newCompanyId();
        installationId = ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE);
        testTenants.linkGithubInstallation(companyId, installationId);
        ownerAccount = testTenants.owner(companyId, null, null, "Olive Owner");
        developer = testTenants.user(companyId, null, null, "Dev Eloper");
        jdbcTemplate.update("UPDATE user_accounts SET company_role = 'DEVELOPER' WHERE user_account_id = ?",
                developer.getUserAccountId());
        payflow = project("payflow");
        docs = project("docs");
        legacy = project("legacy");
        jdbcTemplate.update("UPDATE shared_projects SET shared_project_status = 'APP_ACCESS_REMOVED' WHERE shared_project_id = ?",
                docs.getSharedProjectId());
        // GitHub now: payflow and docs (given back), plus a repository that is not a project; legacy was taken away.
        when(githubAppClient.listInstallationRepositories(installationId)).thenReturn(List.of(
                new GithubAccessibleRepository(owner, "payflow", "main", true),
                new GithubAccessibleRepository(owner, "docs", "main", false),
                new GithubAccessibleRepository(owner, "new-repo", "main", true)));
    }

    @Test
    void theOwnerSeesTheConnectionAndItsRepositoriesAsGithubListsThem() throws Exception {
        MockHttpSession session = sessionOf(ownerAccount);
        mockMvc.perform(get("/api/v1/settings/github").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.connected").value(true))
                .andExpect(jsonPath("$.installations[0].installationId").value(installationId))
                .andExpect(jsonPath("$.installations[0].accountLogin").value("test-owner"))
                .andExpect(jsonPath("$.installations[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.manageOnGithubUrl").value("https://github.com/apps/securedev-test-app/installations/new"))
                .andExpect(jsonPath("$.projectCount").value(3))
                .andExpect(jsonPath("$.disabledProjectCount").value(1));
        String body = mockMvc.perform(get("/api/v1/settings/github/repositories").session(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals(List.of("payflow", "docs", "new-repo"), JsonPath.read(body, "$[*].name"));
        assertEquals(java.util.Arrays.asList("ACTIVE", "APP_ACCESS_REMOVED", null), JsonPath.read(body, "$[*].projectStatus"));
        assertEquals(java.util.Arrays.asList(payflow.getSharedProjectId().intValue(), docs.getSharedProjectId().intValue(), null),
                JsonPath.read(body, "$[*].projectId"));
    }

    @Test
    void checkAgainDisablesWhatGithubTookAwayReenablesWhatCameBackAndAlertsWithALinkHere() throws Exception {
        UserAccount admin = testTenants.user(companyId, null, null, "Ada Admin");
        jdbcTemplate.update("UPDATE user_accounts SET company_role = 'ADMIN' WHERE user_account_id = ?", admin.getUserAccountId());
        mockMvc.perform(post("/api/v1/settings/github/check").session(sessionOf(ownerAccount)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.repositoryCount").value(3))
                .andExpect(jsonPath("$.disabledProjects").value(1))
                .andExpect(jsonPath("$.enabledProjects").value(1));
        Map<Long, String> statuses = Map.of(
                payflow.getSharedProjectId(), statusOf(payflow), docs.getSharedProjectId(), statusOf(docs),
                legacy.getSharedProjectId(), statusOf(legacy));
        assertEquals(Map.of(payflow.getSharedProjectId(), "ACTIVE", docs.getSharedProjectId(), "ACTIVE",
                legacy.getSharedProjectId(), "APP_ACCESS_REMOVED"), statuses);
        assertEquals("3 repositories, 1 disabled, 1 enabled", jdbcTemplate.queryForObject(
                "SELECT audit_target_description FROM audit_events WHERE company_id = ? AND audit_event_type = 'GITHUB_ACCESS_CHECKED'",
                String.class, companyId));
        // Home-G1: a lost repository opens Settings → GitHub; one that is back opens its project page. GitHub made the
        // change (as with a webhook), so every github.manage / projects.manage holder is told; developers are not.
        for (UserAccount manager : List.of(ownerAccount, admin)) {
            assertEquals(List.of("GITHUB_ACCESS_REMOVED /settings/github", "PROJECT_ENABLED /projects/" + docs.getSharedProjectId()),
                    jdbcTemplate.queryForList("SELECT CONCAT(alert_type, ' ', link_route) FROM user_alerts "
                            + "WHERE recipient_user_account_id = ? ORDER BY alert_type", String.class, manager.getUserAccountId()));
        }
        assertTrue(jdbcTemplate.queryForList("SELECT alert_id FROM user_alerts WHERE recipient_user_account_id = ?",
                Long.class, developer.getUserAccountId()).isEmpty());
    }

    @Test
    void onlyGithubManagersMaySeeOrCheckAndAGithubOutageChangesNothing() throws Exception {
        MockHttpSession developerSession = sessionOf(developer);
        mockMvc.perform(get("/api/v1/settings/github").session(developerSession)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/settings/github/repositories").session(developerSession)).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/settings/github/check").session(developerSession)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/settings/github")).andExpect(status().isUnauthorized());

        when(githubAppClient.listInstallationRepositories(installationId)).thenThrow(new ResourceAccessException("down"));
        mockMvc.perform(post("/api/v1/settings/github/check").session(sessionOf(ownerAccount)))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("GitHub did not answer. Please try again in a moment."));
        assertEquals("ACTIVE", statusOf(legacy));
        assertTrue(jdbcTemplate.queryForList("SELECT alert_id FROM user_alerts WHERE company_id = ?", Long.class, companyId).isEmpty());
    }

    // ---------- helpers ----------

    private SharedProject project(String name) {
        SharedProject project = new SharedProject(owner, name, "main", ownerAccount);
        project.setGithubAppInstallationId(installationId);
        project = sharedProjectRepository.save(project);
        projectMemberRepository.save(new ProjectMember(project, ownerAccount, ProjectMemberRole.OWNER, null, ownerAccount));
        return project;
    }

    private String statusOf(SharedProject project) {
        return jdbcTemplate.queryForObject("SELECT shared_project_status FROM shared_projects WHERE shared_project_id = ?",
                String.class, project.getSharedProjectId());
    }

    private MockHttpSession sessionOf(UserAccount userAccount) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        userSessionService.start(userAccount, SignInMethod.PASSWORD, request);
        return (MockHttpSession) request.getSession(false);
    }
}
