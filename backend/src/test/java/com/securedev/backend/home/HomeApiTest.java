package com.securedev.backend.home;

import com.securedev.backend.notification.ProjectNotification;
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
import com.securedev.backend.project.SharedProjectRepository;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Home dashboard, role matrix: OWNER, ADMIN (member of nothing), DEVELOPER with a folder, VIEWER and a custom
 * "Auditor" role each get exactly their projects, updates, activity and summary, never another company's.
 */
@SpringBootTest
@AutoConfigureMockMvc
class HomeApiTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private TestTenants testTenants;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserSessionService userSessionService;
    @Autowired private SharedProjectRepository sharedProjectRepository;
    @Autowired private ProjectMemberRepository projectMemberRepository;
    @Autowired private AuditService auditService;
    @Autowired private CompanyContext companyContext;
    @Autowired private com.securedev.backend.notification.ProjectNotificationRepository projectNotificationRepository;

    private Long companyId;
    private String suffix;
    private UserAccount owner;
    private UserAccount admin;
    private UserAccount developer;
    private UserAccount viewer;
    private UserAccount auditor;
    private SharedProject payflow;
    private SharedProject docs;

    @BeforeEach
    void companyWithRoles() throws Exception {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        companyId = testTenants.newCompanyId();
        testTenants.linkGithubInstallation(companyId, ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE));
        owner = person(companyId, "OWNER", null, "Olive Owner");
        admin = person(companyId, "ADMIN", null, "Ada Admin");
        developer = person(companyId, "DEVELOPER", null, "Dev Eloper");
        viewer = person(companyId, "VIEWER", null, "Vi Ewer");
        jdbcTemplate.update("INSERT INTO company_roles (company_id, role_name, created_at, updated_at) "
                + "VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", companyId, "Auditor " + suffix);
        Long auditorRole = jdbcTemplate.queryForObject("SELECT company_role_id FROM company_roles WHERE role_name = ?",
                Long.class, "Auditor " + suffix);
        jdbcTemplate.update("INSERT INTO company_role_permissions (company_role_id, permission_key) VALUES (?, 'audit.view')",
                auditorRole);
        auditor = person(companyId, "CUSTOM", auditorRole, "Aud Itor");

        payflow = project(owner, "payflow");
        docs = project(owner, "docs");
        projectMemberRepository.save(new ProjectMember(payflow, developer, ProjectMemberRole.MEMBER, "src", owner));
        projectMemberRepository.save(new ProjectMember(payflow, viewer, ProjectMemberRole.MEMBER, null, owner));
        projectMemberRepository.save(new ProjectMember(docs, auditor, ProjectMemberRole.MEMBER, null, owner));

        // The developer's workspace in payflow, running (no git behind it in this test: commits behind unknown).
        String workspaceId = "ws-home" + suffix;
        jdbcTemplate.update("INSERT INTO workspaces (workspace_id, company_id, created_at, status, workspace_directory_path, "
                + "shared_project_id, workspace_user_account_id) VALUES (?, ?, ?, 'READY', ?, ?, ?)", workspaceId, companyId,
                Timestamp.from(Instant.now().minusSeconds(3600)), "/tmp/" + workspaceId, payflow.getSharedProjectId(),
                developer.getUserAccountId());
        jdbcTemplate.update("INSERT INTO workspace_containers (workspace_id, container_id, company_id, created_at, "
                + "last_activity_at, state, shared_project_id) VALUES (?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, "
                + "'RUNNING', ?)", workspaceId, "c-" + suffix, companyId, payflow.getSharedProjectId());

        // Activity: the developer committed in payflow; the owner opened a pull request in docs.
        companyContext.runAs(companyId, () -> {
            auditService.recordAuditEvent(AuditEventType.COMMIT_CREATED, developer.getUserAccountId(),
                    payflow.getSharedProjectId(), "src/secret-path.txt");
            auditService.recordAuditEvent(AuditEventType.PULL_REQUEST_OPENED, owner.getUserAccountId(),
                    docs.getSharedProjectId(), "branch -> main PR #1");
        });
        // Updates: a default-branch update in docs only (announcements are project-channel messages since M).
        companyContext.runAs(companyId, () -> projectNotificationRepository.save(ProjectNotification.defaultBranchUpdated(
                companyId, docs.getSharedProjectId(), "v2 is out", "a".repeat(40), 3, 7)));

        // Another company with its own project, activity and announcement: never on this company's Home.
        Long otherCompany = testTenants.newCompanyId();
        UserAccount stranger = person(otherCompany, "OWNER", null, "Stranger");
        SharedProject secret = project(stranger, "secret-project");
        companyContext.runAs(otherCompany, () -> auditService.recordAuditEvent(AuditEventType.COMMIT_CREATED,
                stranger.getUserAccountId(), secret.getSharedProjectId(), "x"));
    }

    @Test
    void theOwnerSeesEveryProjectTheTeamActivityAndTheAdminSummary() throws Exception {
        Map<String, Object> home = home(owner);
        assertEquals(List.of("acme-" + suffix + "/docs", "acme-" + suffix + "/payflow"), names(home));
        assertEquals(List.of(true, true), JsonPath.read(home, "$.projects[*].member"));
        assertEquals(List.of(true, true), JsonPath.read(home, "$.projects[*].canManageAccess"));
        assertEquals(List.of(2, 3), JsonPath.read(home, "$.projects[*].memberCount"));
        assertEquals(List.of("v2 is out"), JsonPath.read(home, "$.updates[*].title"));
        assertEquals(List.of("MAIN_UPDATED"), JsonPath.read(home, "$.updates[*].type"));
        assertEquals(List.of("PULL_REQUEST_OPENED"), JsonPath.read(home, "$.myActivity[*].type"));
        assertEquals(List.of("Olive Owner", "Dev Eloper"), JsonPath.read(home, "$.teamActivity[*].actorName"));
        assertEquals(5, (Integer) JsonPath.read(home, "$.admin.memberCount"));
        assertEquals(true, JsonPath.read(home, "$.admin.githubConnected"));
        assertNull(JsonPath.read(home, "$.resume")); // no workspace of their own
    }

    @Test
    void anAdminSeesEveryProjectAsNotAMemberAndMayManageAccess() throws Exception {
        Map<String, Object> home = home(admin);
        assertEquals(List.of("acme-" + suffix + "/docs", "acme-" + suffix + "/payflow"), names(home));
        assertEquals(List.of(false, false), JsonPath.read(home, "$.projects[*].member"));
        assertEquals(List.of(true, true), JsonPath.read(home, "$.projects[*].canManageAccess"));
        assertEquals(List.of("NONE", "NONE"), JsonPath.read(home, "$.projects[*].workspaceStatus"));
        assertEquals(2, ((List<?>) JsonPath.read(home, "$.teamActivity")).size());
        assertEquals(5, (Integer) JsonPath.read(home, "$.admin.memberCount"));
    }

    @Test
    void updatesFollowTheProjectsHomeShowsSoProjectManagersGetEveryProjectsUpdates() throws Exception {
        // Home-G2: the admin is in no project but sees both, so they get docs' release note and can mark it read.
        Map<String, Object> adminHome = home(admin);
        assertEquals(List.of("v2 is out"), JsonPath.read(adminHome, "$.updates[*].title"));
        assertEquals(1L, ((Number) JsonPath.read(adminHome, "$.unreadUpdates")).longValue());
        assertEquals(List.of(1, 0), JsonPath.read(adminHome, "$.projects[*].unreadUpdates")); // docs, payflow
        MockHttpSession adminSession = sessionOf(admin);
        mockMvc.perform(get("/api/v1/me/notifications").session(adminSession))
                .andExpect(jsonPath("$.items[*].title").value(org.hamcrest.Matchers.contains("v2 is out")));
        Long updateId = ((Number) JsonPath.read(adminHome, "$.updates[0].id")).longValue();
        mockMvc.perform(post("/api/v1/me/notifications/read").session(adminSession).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"upToId\":" + updateId + "}"))
                .andExpect(jsonPath("$.unreadCount").value(0));
        assertEquals(0L, ((Number) JsonPath.read(home(admin), "$.unreadUpdates")).longValue());

        // Without projects.manage, only the projects one is in: developer and viewer (payflow) get nothing from docs.
        for (UserAccount payflowOnly : List.of(developer, viewer)) {
            Map<String, Object> home = home(payflowOnly);
            assertTrue(((List<?>) JsonPath.read(home, "$.updates")).isEmpty());
            assertEquals(0L, ((Number) JsonPath.read(home, "$.unreadUpdates")).longValue());
            mockMvc.perform(get("/api/v1/me/notifications").session(sessionOf(payflowOnly)))
                    .andExpect(jsonPath("$.items").isEmpty());
        }
    }

    @Test
    void aDeveloperSeesOnlyTheirProjectWithTheFolderTheirWorkspaceAndTheirOwnActivity() throws Exception {
        Map<String, Object> home = home(developer);
        assertEquals(List.of("acme-" + suffix + "/payflow"), names(home));
        assertEquals("src", JsonPath.read(home, "$.projects[0].folder"));
        assertEquals("MEMBER", JsonPath.read(home, "$.projects[0].myRole"));
        assertEquals(false, JsonPath.read(home, "$.projects[0].readOnly"));
        assertEquals(false, JsonPath.read(home, "$.projects[0].canManageAccess"));
        assertNull(JsonPath.read(home, "$.projects[0].memberCount"));
        assertEquals("RUNNING", JsonPath.read(home, "$.projects[0].workspaceStatus"));
        assertNull(JsonPath.read(home, "$.projects[0].commitsBehind"));
        assertEquals("ws-home" + suffix, JsonPath.read(home, "$.resume.workspaceId"));
        assertEquals(List.of("COMMIT_CREATED"), JsonPath.read(home, "$.myActivity[*].type"));
        assertTrue(((List<?>) JsonPath.read(home, "$.updates")).isEmpty());
        assertNull(JsonPath.read(home, "$.teamActivity"));
        assertNull(JsonPath.read(home, "$.admin"));
    }

    @Test
    void aViewerSeesTheirProjectReadOnlyAndNothingElse() throws Exception {
        Map<String, Object> home = home(viewer);
        assertEquals(List.of("acme-" + suffix + "/payflow"), names(home));
        assertEquals(true, JsonPath.read(home, "$.projects[0].readOnly"));
        assertNull(JsonPath.read(home, "$.projects[0].folder"));
        assertEquals("NONE", JsonPath.read(home, "$.projects[0].workspaceStatus"));
        assertNull(JsonPath.read(home, "$.resume"));
        assertTrue(((List<?>) JsonPath.read(home, "$.myActivity")).isEmpty());
        assertNull(JsonPath.read(home, "$.teamActivity"));
        assertNull(JsonPath.read(home, "$.admin"));
    }

    @Test
    void aCustomAuditorSeesTheirProjectsUpdatesAndOnlyThatProjectsTeamActivity() throws Exception {
        Map<String, Object> home = home(auditor);
        assertEquals(List.of("acme-" + suffix + "/docs"), names(home));
        assertEquals(List.of("v2 is out"), JsonPath.read(home, "$.updates[*].title"));
        assertEquals(1L, ((Number) JsonPath.read(home, "$.unreadUpdates")).longValue());
        assertEquals(List.of("PULL_REQUEST_OPENED"), JsonPath.read(home, "$.teamActivity[*].type"));
        assertNull(JsonPath.read(home, "$.admin"));
    }

    @Test
    void noFilePathOrTargetEverReachesHome() throws Exception {
        for (UserAccount person : List.of(owner, admin, developer, viewer, auditor)) {
            String body = mockMvc.perform(get("/api/v1/home").session(sessionOf(person))).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertFalse(body.contains("secret-path"), "audit targets never reach Home");
            assertFalse(body.contains("secret-project") || body.contains("Stranger"), "another company never appears");
        }
    }

    // ---------- helpers ----------

    private Map<String, Object> home(UserAccount person) throws Exception {
        String body = mockMvc.perform(get("/api/v1/home").session(sessionOf(person))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$");
    }

    private static List<String> names(Map<String, Object> home) {
        return JsonPath.read(home, "$.projects[*].name");
    }

    private UserAccount person(Long company, String role, Long customRoleId, String name) {
        UserAccount person = testTenants.user(company, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE),
                role.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8), name);
        jdbcTemplate.update("UPDATE user_accounts SET company_role = ?, custom_role_id = ? WHERE user_account_id = ?",
                role, customRoleId, person.getUserAccountId());
        return testTenants.allRows(UserAccount.class).stream()
                .filter(row -> row.getUserAccountId().equals(person.getUserAccountId())).findFirst().orElseThrow();
    }

    private SharedProject project(UserAccount projectOwner, String name) {
        SharedProject project = sharedProjectRepository.save(new SharedProject("acme-" + suffix, name, "main", projectOwner));
        projectMemberRepository.save(new ProjectMember(project, projectOwner, ProjectMemberRole.OWNER, null, projectOwner));
        return project;
    }

    private MockHttpSession sessionOf(UserAccount userAccount) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        userSessionService.start(userAccount, SignInMethod.PASSWORD, request);
        return (MockHttpSession) request.getSession(false);
    }
}
