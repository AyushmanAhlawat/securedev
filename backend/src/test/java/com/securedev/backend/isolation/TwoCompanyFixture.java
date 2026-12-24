package com.securedev.backend.isolation;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.alert.AlertService;
import com.securedev.backend.alert.AlertType;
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
import com.securedev.backend.workspace.Workspace;
import com.securedev.backend.workspace.WorkspaceRepository;
import com.securedev.backend.workspace.WorkspaceStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature O5: one company with a row of everything a company owns — users (every built-in role and a custom one),
 * invite, GitHub installation, project with members, workspace (with files), container, setup run, service
 * failure, package request, branch, project message, alert, audit, sessions, editor settings, view state, anti-leak,
 * preview, build-file, toolchain and service settings, test definition, gate mode and a test run (Feature T). Built twice (A and B) by the isolation tests.
 */
final class TwoCompanyFixture {

    /** Everything a test needs of one company: ids, sessions and the words that must never leak to the other. */
    record CompanyWorld(Long companyId, String tag, UserAccount owner, UserAccount admin, UserAccount developer,
                        UserAccount viewer, UserAccount customRoleUser, Long customRoleId, Long inviteId,
                        Long installationId, SharedProject project, Long ownerProjectMemberId,
                        Long developerProjectMemberId, String workspaceId, Path workspaceDirectory,
                        Long announcementId, Long alertId, String developerSessionId, Long testRunId,
                        Map<String, MockHttpSession> sessions) {

        MockHttpSession ownerSession() {
            return sessions.get("owner");
        }

        /** Words only this company has: none may appear in an answer to the other company. */
        List<String> markers() {
            return List.of(tag, project.getGithubRepoFullName(), owner.getGithubLogin(), developer.getGithubLogin(),
                    "role-" + tag, "news-" + tag, workspaceId, "secret-of-" + tag);
        }
    }

    private final MockMvc mockMvc;
    private final JdbcTemplate jdbcTemplate;
    private final TestTenants testTenants;
    private final SharedProjectRepository sharedProjectRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final WorkspaceRepository workspaceRepository;
    private final UserSessionService userSessionService;
    private final AlertService alertService;
    private final AuditService auditService;
    private final CompanyContext companyContext;
    private final Path rootDirectory;

    TwoCompanyFixture(MockMvc mockMvc, JdbcTemplate jdbcTemplate, TestTenants testTenants,
                      SharedProjectRepository sharedProjectRepository, ProjectMemberRepository projectMemberRepository,
                      WorkspaceRepository workspaceRepository, UserSessionService userSessionService,
                      AlertService alertService, AuditService auditService, CompanyContext companyContext,
                      Path rootDirectory) {
        this.mockMvc = mockMvc;
        this.jdbcTemplate = jdbcTemplate;
        this.testTenants = testTenants;
        this.sharedProjectRepository = sharedProjectRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.workspaceRepository = workspaceRepository;
        this.userSessionService = userSessionService;
        this.alertService = alertService;
        this.auditService = auditService;
        this.companyContext = companyContext;
        this.rootDirectory = rootDirectory;
    }

    /** {@code repoName}: both companies may connect a repository of the same name (webhook tests). */
    CompanyWorld build(String letter, String repoOwner, String repoName) throws Exception {
        String tag = "co" + letter + UUID.randomUUID().toString().substring(0, 6);
        Long companyId = testTenants.newCompanyId();
        Long installationId = ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE);
        testTenants.linkGithubInstallation(companyId, installationId);

        UserAccount owner = person(companyId, "OWNER", tag);
        UserAccount admin = person(companyId, "ADMIN", tag);
        UserAccount developer = person(companyId, "DEVELOPER", tag);
        UserAccount viewer = person(companyId, "VIEWER", tag);
        UserAccount customRoleUser = person(companyId, "DEVELOPER", tag);
        Map<String, MockHttpSession> sessions = new LinkedHashMap<>();
        sessions.put("owner", sessionOf(owner));
        sessions.put("admin", sessionOf(admin));
        sessions.put("developer", sessionOf(developer));
        sessions.put("viewer", sessionOf(viewer));
        MockHttpSession ownerSession = sessions.get("owner");

        SharedProject project = new SharedProject(repoOwner, repoName, "main", owner);
        project.setGithubAppInstallationId(installationId);
        project = sharedProjectRepository.save(project);
        Long projectId = project.getSharedProjectId();
        Long ownerMemberId = projectMemberRepository.save(new ProjectMember(project, owner, ProjectMemberRole.OWNER, null,
                owner)).getProjectMemberId();
        Long developerMemberId = projectMemberRepository.save(new ProjectMember(project, developer, ProjectMemberRole.MEMBER,
                "src", owner)).getProjectMemberId();

        // Through the API, as the company's owner.
        Long customRoleId = idOf(sendJson(ownerSession, post("/api/v1/roles"),
                "{\"name\":\"role-" + tag + "\",\"permissions\":[\"project.code.write\"]}", 201), "$.customRoleId");
        sendJson(ownerSession, put("/api/v1/members/{id}/role", customRoleUser.getUserAccountId()),
                "{\"customRoleId\":" + customRoleId + "}", 200);
        Long inviteId = idOf(sendJson(ownerSession, post("/api/v1/invites"), "{\"email\":\"invitee-" + tag
                + "@example.com\",\"role\":\"DEVELOPER\",\"projects\":[]}", 201), "$.inviteId");
        // Feature M: a project-channel message (was an announcement before V13); its id is {N} in the matrix.
        Long announcementId = idOf(sendJson(ownerSession, post("/api/v1/messages"),
                "{\"level\":\"INFO\",\"audience\":\"PROJECT\",\"projectId\":" + projectId
                        + ",\"subject\":\"news-" + tag + "\",\"body\":\"secret-of-" + tag + "\"}", 201), "$.messageId");
        sendJson(ownerSession, put("/api/v1/projects/{id}/anti-leak-settings", projectId),
                "{\"copyLineLimit\":7,\"watermarkEnabled\":true,\"bulkReadThreshold\":77}", 200);
        sendJson(ownerSession, put("/api/v1/projects/{id}/preview-settings", projectId), "{\"previewEnabled\":true}", 200);
        sendJson(ownerSession, put("/api/v1/projects/{id}/services", projectId),
                "{\"services\":[{\"name\":\"redis:7\"}],\"setup\":[\"echo secret-of-" + tag + "\"]}", 200);
        sendJson(ownerSession, put("/api/v1/me/editor-settings"), "{\"autosave\":false}", 200);
        sendJson(ownerSession, put("/api/v1/projects/{id}/tests", projectId),
                "{\"commands\":[\"echo secret-of-" + tag + "\"],\"timeoutMinutes\":7}", 200);
        sendJson(ownerSession, put("/api/v1/projects/{id}/tests/gate-mode", projectId), "{\"mode\":\"WARN\"}", 200);

        // The owner's own workspace, with a file, and what running it leaves behind.
        String workspaceId = "ws-" + tag;
        Path workspaceDirectory = rootDirectory.resolve(tag).resolve(workspaceId);
        Files.createDirectories(workspaceDirectory.resolve("src"));
        Files.writeString(workspaceDirectory.resolve("src/App.java"), "class App { String s = \"secret-of-" + tag + "\"; }\n");
        Workspace workspace = new Workspace(workspaceId, project, owner, workspaceDirectory.toString());
        workspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(workspace);
        // Build files (the API refreshes the mirror first: no git here).
        jdbcTemplate.update("INSERT INTO project_build_files (shared_project_id, updated_at, updated_by_user_account_id, "
                + "company_id) VALUES (?, CURRENT_TIMESTAMP, ?, ?)", projectId, owner.getUserAccountId(), companyId);
        jdbcTemplate.update("INSERT INTO project_build_file_names (project_build_files_id, file_name, position) SELECT "
                + "project_build_files_id, 'package.json', 0 FROM project_build_files WHERE shared_project_id = ?", projectId);
        jdbcTemplate.update("INSERT INTO workspace_view_states (company_id, workspace_id, user_account_id, view_state_json, "
                + "updated_at) VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)", companyId, workspaceId, owner.getUserAccountId(),
                "{\"tabs\":[{\"path\":\"src/App.java\",\"line\":1,\"column\":1,\"scrollTop\":0}],\"activePath\":\"src/App.java\"}");
        jdbcTemplate.update("INSERT INTO workspace_containers (workspace_id, container_id, created_at, last_activity_at, "
                + "state, shared_project_id, company_id) VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'RUNNING', ?, ?)",
                workspaceId, "c-" + tag, projectId, companyId);
        jdbcTemplate.update("INSERT INTO workspace_setup_runs (command_count, definition_version, exit_code, finished_at, "
                + "log_truncated, run_state, setup_log, shared_project_id, started_at, workspace_id, company_id) VALUES "
                + "(1, 1, 0, CURRENT_TIMESTAMP, FALSE, 'SUCCEEDED', ?, ?, CURRENT_TIMESTAMP, ?, ?)",
                "secret-of-" + tag, projectId, workspaceId, companyId);
        jdbcTemplate.update("INSERT INTO workspace_service_failures (workspace_id, service_alias, reason, recorded_at, "
                + "company_id) VALUES (?, 'redis', ?, CURRENT_TIMESTAMP, ?)", workspaceId, "secret-of-" + tag, companyId);
        jdbcTemplate.update("INSERT INTO workspace_package_requests (ecosystem, first_seen_at, last_seen_at, package_name, "
                + "package_version, request_count, shared_project_id, user_account_id, workspace_id, company_id) VALUES "
                + "('NPM', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, '1.0.0', 1, ?, ?, ?, ?)", "pkg-" + tag, projectId,
                owner.getUserAccountId(), workspaceId, companyId);
        jdbcTemplate.update("INSERT INTO workspace_branches (base_branch_name, branch_name, created_at, owner_user_account_id, "
                + "shared_project_id, workspace_id, company_id) VALUES ('main', ?, CURRENT_TIMESTAMP, ?, ?, ?, ?)",
                "branch-" + tag, owner.getUserAccountId(), projectId, workspaceId, companyId);

        // Feature T: a finished test run with its log.
        jdbcTemplate.update("INSERT INTO workspace_test_runs (company_id, workspace_id, shared_project_id, user_account_id, "
                + "commit_sha, clean_work_tree, definition_version, run_state, command_count, started_at, finished_at, "
                + "test_log, log_truncated) VALUES (?, ?, ?, ?, ?, TRUE, 1, 'PASSED', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, "
                + "FALSE)", companyId, workspaceId, projectId, owner.getUserAccountId(), "b".repeat(40), "secret-of-" + tag);
        Long testRunId = jdbcTemplate.queryForObject("SELECT MAX(workspace_test_run_id) FROM workspace_test_runs WHERE "
                + "workspace_id = ?", Long.class, workspaceId);

        // An alert to the developer, an audit entry, and the developer's session id.
        companyContext.runAs(companyId, () -> {
            alertService.raise(companyId, AlertType.ACCESS_CHANGED, Set.of(developer.getUserAccountId()), projectId,
                    "alert-" + tag, "secret-of-" + tag, null);
            auditService.recordAuditEvent(AuditEventType.FILE_SAVED, owner.getUserAccountId(), projectId, "src/App.java");
        });
        Long alertId = jdbcTemplate.queryForObject("SELECT MAX(alert_id) FROM user_alerts WHERE recipient_user_account_id = ?",
                Long.class, developer.getUserAccountId());
        String developerSessionId = jdbcTemplate.queryForObject("SELECT user_session_id FROM user_sessions WHERE "
                + "user_account_id = ? AND revoked_at IS NULL", String.class, developer.getUserAccountId());

        return new CompanyWorld(companyId, tag, owner, admin, developer, viewer, customRoleUser, customRoleId, inviteId,
                installationId, project, ownerMemberId, developerMemberId, workspaceId, workspaceDirectory,
                announcementId, alertId, developerSessionId, testRunId, sessions);
    }

    /** Every row the company owns, per table (company_id columns only): must not change when the other company acts. */
    Map<String, Integer> rowCounts(Long companyId) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String table : jdbcTemplate.queryForList("SELECT LOWER(TABLE_NAME) FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE LOWER(COLUMN_NAME) = 'company_id' AND LOWER(TABLE_SCHEMA) = 'public' ORDER BY 1", String.class)) {
            counts.put(table, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE company_id = ?",
                    Integer.class, companyId));
        }
        return counts;
    }

    MockHttpSession sessionOf(UserAccount userAccount) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        userSessionService.start(userAccount, SignInMethod.PASSWORD, request);
        return (MockHttpSession) request.getSession(false);
    }

    private UserAccount person(Long companyId, String role, String tag) {
        UserAccount person = testTenants.user(companyId, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE),
                role.toLowerCase() + "-" + tag + "-" + UUID.randomUUID().toString().substring(0, 4), null);
        jdbcTemplate.update("UPDATE user_accounts SET company_role = ? WHERE user_account_id = ?", role,
                person.getUserAccountId());
        return person;
    }

    private String sendJson(MockHttpSession session,
                            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
                            String json, int expectedStatus) throws Exception {
        return mockMvc.perform(request.session(session).contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString();
    }

    private static Long idOf(String json, String path) {
        return ((Number) JsonPath.read(json, path)).longValue();
    }

    static Path createRootDirectory() {
        try {
            return Files.createTempDirectory("securedev-o5-isolation-");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
