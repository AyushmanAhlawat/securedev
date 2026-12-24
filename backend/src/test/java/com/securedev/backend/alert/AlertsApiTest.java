package com.securedev.backend.alert;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.auth.SignInMethod;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.company.TestTenants;
import com.securedev.backend.project.ProjectMember;
import com.securedev.backend.project.ProjectMemberRepository;
import com.securedev.backend.project.ProjectMemberRole;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.project.SharedProjectAppAccessService;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.project.SharedProjectStatus;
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
import org.springframework.test.web.servlet.MockMvc;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Home dashboard alerts: made by the events that already exist; each reaches only the people it is for (the member
 * it is about, or the holders of a permission; never the person who acted); read/unread per person; 90 days.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AlertsApiTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private TestTenants testTenants;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserSessionService userSessionService;
    @Autowired private SharedProjectRepository sharedProjectRepository;
    @Autowired private ProjectMemberRepository projectMemberRepository;
    @Autowired private SharedProjectAppAccessService sharedProjectAppAccessService;
    @Autowired private AuditService auditService;
    @Autowired private AlertService alertService;
    @Autowired private CompanyContext companyContext;

    private Long companyId;
    private String suffix;
    private UserAccount owner;
    private UserAccount admin;
    private UserAccount developer;
    private UserAccount viewer;
    private SharedProject payflow;
    private long installationId;

    @BeforeEach
    void company() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        companyId = testTenants.newCompanyId();
        installationId = ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE);
        testTenants.linkGithubInstallation(companyId, installationId);
        owner = person("OWNER", "Olive Owner");
        admin = person("ADMIN", "Ada Admin");
        developer = person("DEVELOPER", "Dev Eloper");
        viewer = person("VIEWER", "Vi Ewer");
        payflow = sharedProjectRepository.save(new SharedProject("acme-" + suffix, "payflow", "main", owner));
        payflow.setGithubAppInstallationId(installationId);
        payflow = sharedProjectRepository.save(payflow);
        projectMemberRepository.save(new ProjectMember(payflow, owner, ProjectMemberRole.OWNER, null, owner));
        projectMemberRepository.save(new ProjectMember(payflow, developer, ProjectMemberRole.MEMBER, "src", owner));
    }

    @Test
    void aRoleChangeAlertsTheMemberItIsAboutAndNotTheOwnerWhoMadeIt() throws Exception {
        mockMvc.perform(put("/api/v1/members/{id}/role", developer.getUserAccountId()).session(sessionOf(owner))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"VIEWER\"}"))
                .andExpect(status().isOk());
        assertEquals(List.of("ACCESS_CHANGED"), typesOf(developer));
        assertEquals(List.of("Your role is now Viewer"), titlesOf(developer));
        assertTrue(typesOf(owner).stream().noneMatch("ACCESS_CHANGED"::equals));
        assertTrue(typesOf(admin).isEmpty() && typesOf(viewer).isEmpty());
    }

    @Test
    void projectAccessChangesAlertTheMemberWithALinkToTheProject() throws Exception {
        mockMvc.perform(post("/api/v1/projects/{id}/members", payflow.getSharedProjectId()).session(sessionOf(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userAccountId\":" + viewer.getUserAccountId() + ",\"sharedFolderPath\":\"docs\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(get("/api/v1/me/alerts").session(sessionOf(viewer)))
                .andExpect(jsonPath("$.items[0].type").value("ACCESS_CHANGED"))
                .andExpect(jsonPath("$.items[0].title").value("You now have access to acme-" + suffix + "/payflow"))
                .andExpect(jsonPath("$.items[0].link").value("/projects/" + payflow.getSharedProjectId()))
                .andExpect(jsonPath("$.items[0].severity").value("INFO"));
    }

    /** Feature T: a failed run alerts the person who ran it; skipped tests alert the project's settings managers. */
    @Test
    void testFailuresGoToTheRunnerAndBypassesToTheProjectsManagers() {
        Long projectId = payflow.getSharedProjectId();
        companyContext.runAs(companyId, () -> {
            auditService.recordAuditEvent(AuditEventType.TEST_RUN_FAILED, developer.getUserAccountId(), projectId,
                    "ws-1: abc1234, command 1 of 1 failed (exit 1), 3s", developer.getUserAccountId());
            auditService.recordAuditEvent(AuditEventType.TEST_GATE_BYPASSED, admin.getUserAccountId(), projectId,
                    "push b @ abc1234 (FAILED): prod is down");
        });
        assertEquals(List.of("TEST_FAILED"), typesOf(developer));
        assertEquals(List.of("Tests failed in your acme-" + suffix + "/payflow workspace"), titlesOf(developer));
        assertTrue(typesOf(owner).contains("TEST_GATE_BYPASSED"), "the owner manages payflow's settings");
        assertTrue(typesOf(admin).stream().noneMatch("TEST_GATE_BYPASSED"::equals), "never whoever skipped them");
        assertTrue(typesOf(viewer).isEmpty());
        assertEquals(List.of("push b @ abc1234 (FAILED): prod is down /projects/" + projectId + "?section=tests"),
                jdbcTemplate.queryForList("SELECT CONCAT(body, ' ', link_route) FROM user_alerts WHERE recipient_user_account_id = ? "
                        + "AND alert_type = 'TEST_GATE_BYPASSED'", String.class, owner.getUserAccountId()));
    }

    @Test
    void teamSecurityAndGithubAlertsReachOnlyTheRolesAllowedToSeeThem() throws Exception {
        companyContext.runAs(companyId, () -> {
            auditService.recordAuditEvent(AuditEventType.INVITE_ACCEPTED, viewer.getUserAccountId(), null, "invite #1");
            auditService.recordAuditEvent(AuditEventType.ACCOUNT_LOCKED, developer.getUserAccountId(), null, null);
        });
        companyContext.runAs(companyId, () -> sharedProjectAppAccessService.disableProjectsForInstallation(installationId,
                SharedProjectStatus.APP_ACCESS_REMOVED));

        // members.manage / members.invite: owner and admin, not the new member themselves.
        assertTrue(typesOf(owner).contains("INVITE_ACCEPTED") && typesOf(admin).contains("INVITE_ACCEPTED"));
        // audit.view: owner and admin; never the locked member or a developer/viewer.
        assertTrue(typesOf(owner).contains("SECURITY_ACCOUNT_LOCKED") && typesOf(admin).contains("SECURITY_ACCOUNT_LOCKED"));
        // github.manage / projects.manage: owner and admin.
        assertTrue(typesOf(owner).contains("GITHUB_ACCESS_REMOVED") && typesOf(admin).contains("GITHUB_ACCESS_REMOVED"));
        assertTrue(typesOf(developer).isEmpty(), "developers get none of these");
        assertTrue(typesOf(viewer).isEmpty(), "nor the member who joined");
        mockMvc.perform(get("/api/v1/me/alerts").param("severity", "CRITICAL").session(sessionOf(admin)))
                .andExpect(jsonPath("$.items[*].type").value(org.hamcrest.Matchers.containsInAnyOrder(
                        "SECURITY_ACCOUNT_LOCKED", "GITHUB_ACCESS_REMOVED")));
    }

    @Test
    void antiLeakAndPreviewChangesAlertTheProjectsMembersWithALinkToTheTab() throws Exception {
        mockMvc.perform(put("/api/v1/projects/{id}/anti-leak-settings", payflow.getSharedProjectId()).session(sessionOf(owner))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"copyLineLimit\":3,\"watermarkEnabled\":true}"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/projects/{id}/preview-settings", payflow.getSharedProjectId()).session(sessionOf(owner))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"previewEnabled\":true}"))
                .andExpect(status().isOk());
        String tab = "/projects/" + payflow.getSharedProjectId() + "?section=anti-leak";
        assertEquals(List.of("ANTI_LEAK_SETTINGS_CHANGED " + tab, "PREVIEW_ENABLED " + tab), jdbcTemplate.queryForList(
                "SELECT CONCAT(alert_type, ' ', link_route) FROM user_alerts WHERE recipient_user_account_id = ? ORDER BY alert_id",
                String.class, developer.getUserAccountId()));
        assertEquals(List.of("Anti-leak settings of acme-" + suffix + "/payflow changed"), jdbcTemplate.queryForList(
                "SELECT title FROM user_alerts WHERE recipient_user_account_id = ? AND alert_type = 'ANTI_LEAK_SETTINGS_CHANGED'",
                String.class, developer.getUserAccountId()));
        assertTrue(typesOf(owner).stream().noneMatch("ANTI_LEAK_SETTINGS_CHANGED"::equals), "never to whoever changed it");
        assertTrue(typesOf(viewer).isEmpty(), "not a member of the project");
    }

    @Test
    void aSignInAlertsOnlyTheAccountThatSignedIn() {
        companyContext.runAs(companyId, () -> auditService.recordAuditEvent(AuditEventType.LOGIN_SUCCEEDED,
                developer.getUserAccountId(), null, "method: authenticator"));
        assertEquals(List.of("SESSION_NEW"), typesOf(developer));
        assertTrue(typesOf(owner).isEmpty());
    }

    @Test
    void readUnreadMarkAllAndNobodyTouchesAnotherPersonsAlert() throws Exception {
        for (int i = 0; i < 3; i++) {
            alertService.raise(companyId, AlertType.SESSION_NEW, List.of(developer.getUserAccountId()), null,
                    "Sign-in " + i, null, null);
        }
        alertService.raise(companyId, AlertType.SESSION_NEW, List.of(owner.getUserAccountId()), null, "Owner's", null, null);
        MockHttpSession developerSession = sessionOf(developer);
        mockMvc.perform(get("/api/v1/me/alerts/unread-count").session(developerSession))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.unreadCount").value(3));
        String page = mockMvc.perform(get("/api/v1/me/alerts").param("limit", "2").session(developerSession))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].title").value("Sign-in 2"))
                .andReturn().getResponse().getContentAsString();
        Long nextBeforeId = ((Number) JsonPath.read(page, "$.nextBeforeId")).longValue();
        mockMvc.perform(get("/api/v1/me/alerts").param("beforeId", nextBeforeId.toString()).session(developerSession))
                .andExpect(jsonPath("$.items[*].title").value(org.hamcrest.Matchers.contains("Sign-in 0")));

        Long first = ((Number) JsonPath.read(page, "$.items[0].alertId")).longValue();
        mockMvc.perform(post("/api/v1/me/alerts/{id}/read", first).session(developerSession))
                .andExpect(jsonPath("$.unreadCount").value(2));
        mockMvc.perform(get("/api/v1/me/alerts").param("unreadOnly", "true").session(developerSession))
                .andExpect(jsonPath("$.items.length()").value(2));
        Long ownersAlert = jdbcTemplate.queryForObject("SELECT alert_id FROM user_alerts WHERE recipient_user_account_id = ?",
                Long.class, owner.getUserAccountId());
        mockMvc.perform(post("/api/v1/me/alerts/{id}/read", ownersAlert).session(developerSession))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/me/alerts/read-all").session(developerSession))
                .andExpect(jsonPath("$.unreadCount").value(0));
        mockMvc.perform(get("/api/v1/me/alerts/unread-count").session(sessionOf(owner)))
                .andExpect(jsonPath("$.unreadCount").value(1)); // the owner's alert is untouched
    }

    @Test
    void alertsAreKeptNinetyDaysAndAnotherCompanysNeverShow() throws Exception {
        alertService.raise(companyId, AlertType.SESSION_NEW, List.of(developer.getUserAccountId()), null, "Old", null, null);
        alertService.raise(companyId, AlertType.SESSION_NEW, List.of(developer.getUserAccountId()), null, "Recent", null, null);
        jdbcTemplate.update("UPDATE user_alerts SET created_at = ? WHERE recipient_user_account_id = ? AND title = 'Old'",
                Timestamp.from(Instant.now().minus(91, ChronoUnit.DAYS)), developer.getUserAccountId());
        assertTrue(alertService.deleteExpired() >= 1);
        assertEquals(List.of("Recent"), titlesOf(developer));

        // A recipient id from another company is never stored in this company.
        Long otherCompany = testTenants.newCompanyId();
        UserAccount stranger = testTenants.user(otherCompany, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE),
                "stranger-" + suffix, null);
        alertService.raise(companyId, AlertType.SESSION_NEW, List.of(stranger.getUserAccountId()), null, "Wrong", null, null);
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_alerts WHERE recipient_user_account_id = ?",
                Integer.class, stranger.getUserAccountId()));
    }

    // ---------- helpers ----------

    private List<String> typesOf(UserAccount person) {
        return jdbcTemplate.queryForList("SELECT alert_type FROM user_alerts WHERE company_id = ? AND recipient_user_account_id = ? "
                + "ORDER BY alert_id", String.class, companyId, person.getUserAccountId());
    }

    private List<String> titlesOf(UserAccount person) {
        return jdbcTemplate.queryForList("SELECT title FROM user_alerts WHERE company_id = ? AND recipient_user_account_id = ? "
                + "ORDER BY alert_id", String.class, companyId, person.getUserAccountId());
    }

    private UserAccount person(String role, String name) {
        UserAccount person = testTenants.user(companyId, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE),
                role.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8), name);
        jdbcTemplate.update("UPDATE user_accounts SET company_role = ? WHERE user_account_id = ?", role,
                person.getUserAccountId());
        return person;
    }

    /** A session made directly (no sign-in audit, so no SESSION_NEW alert of its own). */
    private MockHttpSession sessionOf(UserAccount userAccount) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        userSessionService.start(userAccount, SignInMethod.PASSWORD, request);
        return (MockHttpSession) request.getSession(false);
    }
}
