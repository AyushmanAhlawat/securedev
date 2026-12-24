package com.securedev.backend.company;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Feature O1: the Flyway migrations on a database shaped like today's live one (V1 = the baseline) move every row into
 * "DM Infotech", make GitHub-based users INVITED, and leave a new database without companies. Runs on H2 (MySQL
 * mode); with -Dsecuredev.test.mysql-url=... (an empty scratch MySQL database) the same checks run on MySQL.
 */
class SchemaMigrationTest {

    @Test
    void liveShapedDataMovesIntoDmInfotech() {
        checkDataMigration(h2());
    }

    @Test
    void aNewDatabaseStartsWithoutCompanies() {
        DataSource dataSource = h2();
        migrate(dataSource, null);
        assertEquals(0, new JdbcTemplate(dataSource).queryForObject("SELECT COUNT(*) FROM companies", Integer.class));
    }

    @Test
    @EnabledIfSystemProperty(named = "securedev.test.mysql-url", matches = ".+")
    void liveShapedDataMovesIntoDmInfotechOnMysql() throws Exception {
        DriverManagerDataSource scratchDatabase = new DriverManagerDataSource(
                System.getProperty("securedev.test.mysql-url"), System.getProperty("securedev.test.mysql-user"),
                System.getProperty("securedev.test.mysql-password"));
        // The scratch database may hold an earlier run: start empty.
        try (var connection = scratchDatabase.getConnection(); var statement = connection.createStatement()) {
            String database = connection.getCatalog();
            statement.execute("DROP DATABASE `" + database + "`");
            statement.execute("CREATE DATABASE `" + database + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }
        checkDataMigration(scratchDatabase);
    }

    private static void checkDataMigration(DataSource dataSource) {
        migrate(dataSource, "1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        insertLiveShapedRows(jdbc);

        migrate(dataSource, null);

        assertEquals(List.of("DM Infotech|dm-infotech|ACTIVE"), jdbc.queryForList(
                "SELECT CONCAT(name, '|', slug, '|', company_status) FROM companies", String.class));
        Long companyId = jdbc.queryForObject("SELECT company_id FROM companies", Long.class);
        for (String table : List.of("user_accounts", "shared_projects", "project_members", "workspaces",
                "workspace_containers", "workspace_branches", "workspace_setup_runs", "workspace_package_requests",
                "project_service_definitions", "project_toolchains", "project_toolchain_settings",
                "project_anti_leak_settings", "project_build_files", "project_notifications",
                "project_notification_changed_paths", "user_notification_read_markers", "audit_events",
                "github_webhook_deliveries")) {
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM " + table
                    + " WHERE company_id IS NULL OR company_id <> ?", Integer.class, companyId), table);
            assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class) > 0, table);
        }
        assertEquals(List.of("INVITED", "INVITED"), jdbc.queryForList(
                "SELECT user_status FROM user_accounts ORDER BY user_account_id", String.class));
        assertEquals(List.of(1), jdbc.queryForList("SELECT attempt_number FROM workspace_setup_runs", Integer.class));
        // V4: whoever owns a project owns the company it moved into; the others are members (V6: DEVELOPER);
        // no one has a password.
        assertEquals(List.of("OWNER", "DEVELOPER"), jdbc.queryForList(
                "SELECT company_role FROM user_accounts ORDER BY user_account_id", String.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM user_accounts WHERE password_hash IS NOT NULL "
                + "OR totp_secret_encrypted IS NOT NULL OR failed_login_count <> 0", Integer.class));

        // V5: the installation already in use belongs to DM Infotech, so it passes the onboarding gate.
        assertEquals(List.of("77|" + companyId + "|acme|ACTIVE"), jdbc.queryForList("SELECT CONCAT("
                + "github_installation_id, '|', company_id, '|', account_login, '|', installation_status) "
                + "FROM github_installations", String.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM companies WHERE team_invite_skipped_at IS NOT NULL",
                Integer.class));

        // Unique per company: the same email in another company is a separate account; twice in one company is not.
        jdbc.update("INSERT INTO companies (name, slug, company_status, created_at) "
                + "VALUES ('Other', 'other-co', 'ACTIVE', CURRENT_TIMESTAMP)");
        Long otherCompanyId = jdbc.queryForObject("SELECT company_id FROM companies WHERE slug = 'other-co'", Long.class);
        jdbc.update("UPDATE user_accounts SET email = 'a@example.com' WHERE user_account_id = 1");
        jdbc.update(insertUser(otherCompanyId, "a@example.com", 1001L));
        assertThrows(Exception.class, () -> jdbc.update(insertUser(companyId, "a@example.com", null)));
        assertThrows(Exception.class, () -> jdbc.update(
                "INSERT INTO companies (name, slug, company_status, created_at) "
                        + "VALUES ('Again', 'other-co', 'ACTIVE', CURRENT_TIMESTAMP)"));
        // The same repository may be connected by two companies.
        jdbc.update(insertUser(otherCompanyId, "b@example.com", null));
        Long otherUserId = jdbc.queryForObject(
                "SELECT user_account_id FROM user_accounts WHERE email = 'b@example.com'", Long.class);
        jdbc.update("INSERT INTO shared_projects (created_at, default_branch_name, github_repo_name, github_repo_owner, "
                + "owner_user_account_id, company_id, shared_project_status) "
                + "VALUES (CURRENT_TIMESTAMP, 'main', 'demo', 'acme', ?, ?, 'ACTIVE')",
                otherUserId, otherCompanyId);
        // V6: roles are the four built-ins or CUSTOM; MEMBER is gone; REMOVED is a status; invite tokens are unique.
        assertThrows(Exception.class, () -> jdbc.update(
                "UPDATE user_accounts SET company_role = 'MEMBER' WHERE user_account_id = 1"));
        jdbc.update("UPDATE user_accounts SET user_status = 'REMOVED' WHERE user_account_id = ?", otherUserId);
        jdbc.update("INSERT INTO company_roles (company_id, role_name, created_at, updated_at) "
                + "VALUES (?, 'Recruiter', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", companyId);
        Long roleId = jdbc.queryForObject("SELECT company_role_id FROM company_roles", Long.class);
        jdbc.update("INSERT INTO company_role_permissions (company_role_id, permission_key) VALUES (?, 'members.invite')",
                roleId);
        jdbc.update("UPDATE user_accounts SET company_role = 'CUSTOM', custom_role_id = ? WHERE user_account_id = 2",
                roleId);
        assertThrows(Exception.class, () -> jdbc.update("INSERT INTO company_roles (company_id, role_name, created_at, "
                + "updated_at) VALUES (?, 'Recruiter', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", companyId));
        String insertInvite = "INSERT INTO invites (company_id, email, company_role, custom_role_id, token_hash, "
                + "invite_status, invited_by_user_account_id, created_at, expires_at, last_sent_at, send_count) "
                + "VALUES (?, 'a@example.com', 'CUSTOM', ?, 'same-hash', 'PENDING', 1, CURRENT_TIMESTAMP, "
                + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 1)";
        jdbc.update(insertInvite, companyId, roleId);
        assertThrows(Exception.class, () -> jdbc.update(insertInvite, companyId, roleId));
        jdbc.update("INSERT INTO invite_project_access (invite_id, shared_project_id, shared_folder_path) "
                + "SELECT invite_id, 1, 'src' FROM invites");
        assertThrows(Exception.class, () -> jdbc.update("DELETE FROM company_roles WHERE company_role_id = ?", roleId));
        jdbc.update("UPDATE user_accounts SET company_role = 'DEVELOPER', custom_role_id = NULL WHERE user_account_id = 2");
        jdbc.update("DELETE FROM company_roles WHERE company_role_id = ?", roleId); // an old invite does not block it
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM company_role_permissions", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM invites WHERE custom_role_id IS NULL", Integer.class));

        // V10: an existing project's bulk-read detection is on, at the server's threshold until one is set (10..10000).
        assertEquals(List.of("true null"), jdbc.queryForList("SELECT CONCAT(CASE WHEN bulk_read_detection_enabled THEN 'true' ELSE "
                + "'false' END, ' ', COALESCE(CAST(bulk_read_threshold AS CHAR), 'null')) FROM project_anti_leak_settings", String.class));
        assertThrows(Exception.class, () -> jdbc.update("UPDATE project_anti_leak_settings SET bulk_read_threshold = 5"));
        jdbc.update("UPDATE project_anti_leak_settings SET bulk_read_threshold = 50");

        // V11 (Feature T): one definition per project and state, known states/sources/modes; runs go with their workspace.
        String definition = "INSERT INTO project_test_definitions (company_id, shared_project_id, definition_state, "
                + "definition_source, commands_json, timeout_seconds, definition_version, updated_at) VALUES (?, 1, ?, ?, "
                + "'[\"npm test\"]', 600, 1, CURRENT_TIMESTAMP)";
        jdbc.update(definition, companyId, "CONFIRMED", "MANUAL");
        assertThrows(Exception.class, () -> jdbc.update(definition, companyId, "CONFIRMED", "MANUAL"));
        assertThrows(Exception.class, () -> jdbc.update(definition, companyId, "MAYBE", "MANUAL"));
        assertThrows(Exception.class, () -> jdbc.update(definition, companyId, "PROPOSED", "GUESSED"));
        jdbc.update("INSERT INTO project_test_settings (shared_project_id, company_id, gate_mode, updated_by_user_account_id, "
                + "updated_at) VALUES (1, ?, 'WARN', 1, CURRENT_TIMESTAMP)", companyId);
        assertThrows(Exception.class, () -> jdbc.update("UPDATE project_test_settings SET gate_mode = 'SOMETIMES'"));
        String run = "INSERT INTO workspace_test_runs (company_id, workspace_id, shared_project_id, user_account_id, commit_sha, "
                + "clean_work_tree, definition_version, run_state, command_count, started_at, log_truncated) VALUES (?, 'ws-1', 1, "
                + "2, 'abc', TRUE, 1, ?, 1, CURRENT_TIMESTAMP, FALSE)";
        jdbc.update(run, companyId, "PASSED");
        assertThrows(Exception.class, () -> jdbc.update(run, companyId, "SKIPPED"));

        // V9: one view state per member and workspace, gone with its workspace; one settings row per member.
        jdbc.update("INSERT INTO workspace_view_states (company_id, workspace_id, user_account_id, view_state_json, updated_at) "
                + "VALUES (?, 'ws-1', 2, '{}', CURRENT_TIMESTAMP)", companyId);
        assertThrows(Exception.class, () -> jdbc.update("INSERT INTO workspace_view_states (company_id, workspace_id, "
                + "user_account_id, view_state_json, updated_at) VALUES (?, 'ws-1', 2, '{}', CURRENT_TIMESTAMP)", companyId));
        assertThrows(Exception.class, () -> jdbc.update("INSERT INTO workspace_view_states (company_id, workspace_id, "
                + "user_account_id, view_state_json, updated_at) VALUES (?, 'ws-none', 2, '{}', CURRENT_TIMESTAMP)", companyId));
        jdbc.update("INSERT INTO user_editor_settings (user_account_id, company_id, autosave_enabled, updated_at) "
                + "VALUES (2, ?, FALSE, CURRENT_TIMESTAMP)", companyId);
        jdbc.update("DELETE FROM workspace_containers WHERE workspace_id = 'ws-1'");
        jdbc.update("DELETE FROM workspaces WHERE workspace_id = 'ws-1'");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM workspace_view_states", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM workspace_test_runs", Integer.class));

        // V8 then V13 (Feature M): the announcement became a project-channel message (NOTICE → INFO) and left the
        // notifications; categories are still checked; alerts need a known level (WARNING is now IMPORTANT).
        assertEquals(List.of("Hello|Welcome|INFO|PROJECT|1|1"), jdbc.queryForList("SELECT CONCAT(subject, '|', body, '|', "
                + "message_level, '|', audience_kind, '|', shared_project_id, '|', sender_user_account_id) FROM messages",
                String.class));
        assertEquals(List.of(companyId), jdbc.queryForList("SELECT company_id FROM messages", Long.class));
        assertEquals(List.of("MAIN_UPDATED"), jdbc.queryForList("SELECT notification_type FROM project_notifications",
                String.class));
        jdbc.update("INSERT INTO user_alerts (company_id, recipient_user_account_id, alert_type, severity, title, created_at) "
                + "VALUES (?, 1, 'SESSION_NEW', 'IMPORTANT', 'New sign-in', CURRENT_TIMESTAMP)", companyId);
        assertThrows(Exception.class, () -> jdbc.update("INSERT INTO user_alerts (company_id, recipient_user_account_id, "
                + "alert_type, severity, title, created_at) VALUES (?, 1, 'SESSION_NEW', 'WARNING', 'x', CURRENT_TIMESTAMP)", companyId));
        assertThrows(Exception.class, () -> jdbc.update("UPDATE project_notifications SET category = 'GOSSIP'"));
        jdbc.update("INSERT INTO user_alerts (company_id, recipient_user_account_id, alert_type, severity, title, created_at) "
                + "VALUES (?, 1, 'SESSION_NEW', 'INFO', 'New sign-in', CURRENT_TIMESTAMP)", companyId);
        assertThrows(Exception.class, () -> jdbc.update("INSERT INTO user_alerts (company_id, recipient_user_account_id, "
                + "alert_type, severity, title, created_at) VALUES (?, 1, 'SESSION_NEW', 'LOUD', 'x', CURRENT_TIMESTAMP)", companyId));

        // V7 (G-O4): a delivery's reason is its outcome reason.
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM github_webhook_deliveries WHERE delivery_id = 'd-1' "
                + "AND outcome_reason IS NULL", Integer.class));

        // An installation belongs to one company only.
        assertThrows(Exception.class, () -> jdbc.update("INSERT INTO github_installations (github_installation_id, "
                + "company_id, account_login, installation_status, linked_at) VALUES (77, ?, 'acme', 'ACTIVE', "
                + "CURRENT_TIMESTAMP)", otherCompanyId));
        assertThrows(Exception.class, () -> jdbc.update("INSERT INTO github_installations (github_installation_id, "
                + "company_id, account_login, installation_status, linked_at) VALUES (78, ?, 'acme', 'GONE', "
                + "CURRENT_TIMESTAMP)", otherCompanyId));
        // RESTRICT: a company with data, a user with a workspace cannot vanish. CASCADE: a project's settings go with it.
        assertThrows(Exception.class, () -> jdbc.update("DELETE FROM companies WHERE company_id = ?", companyId));
        assertThrows(Exception.class, () -> jdbc.update("DELETE FROM user_accounts WHERE user_account_id = 2"));
        jdbc.update("DELETE FROM project_notifications");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM project_notification_changed_paths", Integer.class));
    }

    private static String insertUser(Long companyId, String email, Long githubUserId) {
        return "INSERT INTO user_accounts (created_at, last_login_at, company_id, email, github_user_id, user_status) "
                + "VALUES (CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, " + companyId + ", '" + email + "', " + githubUserId
                + ", 'ACTIVE')";
    }

    /** One of everything, as the live database holds it before Feature O (V1 columns only). */
    static void insertLiveShapedRows(JdbcTemplate jdbc) {
        jdbc.update("INSERT INTO user_accounts (user_account_id, created_at, display_name, github_login, github_user_id, "
                + "last_login_at) VALUES (1, CURRENT_TIMESTAMP, 'Owner', 'owner', 1001, CURRENT_TIMESTAMP), "
                + "(2, CURRENT_TIMESTAMP, 'Member', 'member', 1002, CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO shared_projects (shared_project_id, created_at, default_branch_name, github_repo_name, "
                + "github_repo_owner, owner_user_account_id, github_app_installation_id, shared_project_status) "
                + "VALUES (1, CURRENT_TIMESTAMP, 'main', 'demo', 'acme', 1, 77, 'ACTIVE')");
        jdbc.update("INSERT INTO project_members (created_at, project_member_role, shared_folder_path, "
                + "invited_by_user_account_id, member_user_account_id, shared_project_id) VALUES "
                + "(CURRENT_TIMESTAMP, 'OWNER', NULL, NULL, 1, 1), (CURRENT_TIMESTAMP, 'MEMBER', 'src', 1, 2, 1)");
        jdbc.update("INSERT INTO workspaces (workspace_id, created_at, status, workspace_directory_path, "
                + "shared_project_id, workspace_user_account_id) VALUES ('ws-1', CURRENT_TIMESTAMP, 'READY', '/w/ws-1', 1, 2)");
        jdbc.update("INSERT INTO workspace_containers (workspace_id, container_id, created_at, last_activity_at, state, "
                + "shared_project_id) VALUES ('ws-1', 'c1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'RUNNING', 1)");
        // A branch record outlives its workspace (live data has such rows).
        jdbc.update("INSERT INTO workspace_branches (base_branch_name, branch_name, created_at, owner_user_account_id, "
                + "shared_project_id, workspace_id) VALUES ('main', 'feature/a', CURRENT_TIMESTAMP, 2, 1, 'ws-gone')");
        jdbc.update("INSERT INTO workspace_setup_runs (command_count, definition_version, log_truncated, run_state, "
                + "shared_project_id, started_at, workspace_id) VALUES (1, 1, 0, 'SUCCEEDED', 1, CURRENT_TIMESTAMP, 'ws-1')");
        jdbc.update("INSERT INTO workspace_package_requests (ecosystem, first_seen_at, last_seen_at, package_name, "
                + "package_version, request_count, shared_project_id, user_account_id, workspace_id) "
                + "VALUES ('NPM', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'left-pad', '1.0.0', 1, 1, 2, 'ws-1')");
        jdbc.update("INSERT INTO project_service_definitions (definition_json, definition_source, definition_state, "
                + "definition_version, shared_project_id, updated_at) VALUES ('{}', 'OWNER', 'CONFIRMED', 1, 1, CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO project_toolchains (recorded_at, requested_version, shared_project_id, state, tool_name) "
                + "VALUES (CURRENT_TIMESTAMP, '22', 1, 'CONFIRMED', 'node')");
        jdbc.update("INSERT INTO project_toolchain_settings (shared_project_id, tauri_image_enabled, updated_at, "
                + "updated_by_user_account_id) VALUES (1, 0, CURRENT_TIMESTAMP, 1)");
        jdbc.update("INSERT INTO project_anti_leak_settings (copy_line_limit, shared_project_id, updated_at, "
                + "updated_by_user_account_id, watermark_enabled) VALUES (10, 1, CURRENT_TIMESTAMP, 1, 1)");
        jdbc.update("INSERT INTO project_build_files (project_build_files_id, shared_project_id, updated_at, "
                + "updated_by_user_account_id) VALUES (1, 1, CURRENT_TIMESTAMP, 1)");
        jdbc.update("INSERT INTO project_build_file_names (project_build_files_id, file_name, position) "
                + "VALUES (1, 'package.json', 0)");
        jdbc.update("INSERT INTO project_notifications (project_notification_id, created_at, notification_type, "
                + "shared_project_id, title, new_commit_id) VALUES (1, CURRENT_TIMESTAMP, 'MAIN_UPDATED', 1, 'main updated', "
                + "'" + "c".repeat(40) + "')");
        jdbc.update("INSERT INTO project_notifications (project_notification_id, created_at, notification_type, "
                + "shared_project_id, title, body, created_by_user_account_id) VALUES (2, CURRENT_TIMESTAMP, 'ANNOUNCEMENT', "
                + "1, 'Hello', 'Welcome', 1)");
        jdbc.update("INSERT INTO project_notification_changed_paths (changed_path, project_notification_id) "
                + "VALUES ('src/a.txt', 1)");
        jdbc.update("INSERT INTO user_notification_read_markers (last_read_notification_id, shared_project_id, "
                + "updated_at, user_account_id) VALUES (1, 1, CURRENT_TIMESTAMP, 2)");
        jdbc.update("INSERT INTO audit_events (actor_user_account_id, audit_event_type, occurred_at, shared_project_id) "
                + "VALUES (1, 'PROJECT_CONNECTED', CURRENT_TIMESTAMP, 1)");
        jdbc.update("INSERT INTO github_webhook_deliveries (delivery_id, event_type, installation_id, received_at, status) "
                + "VALUES ('d-1', 'push', 77, CURRENT_TIMESTAMP, 'PROCESSED')");
    }

    /**
     * One connection kept open: H2 2.4 breaks a CHECK with string literals once the connection that created it is
     * closed ("Check constraint invalid ... database has been closed"); the app's pool keeps its connections open.
     */
    private static DataSource h2() {
        return new SingleConnectionDataSource("jdbc:h2:mem:migration-" + UUID.randomUUID() + ";MODE=MySQL",
                "sa", "", true);
    }

    private static void migrate(DataSource dataSource, String targetVersion) {
        var configuration = Flyway.configure().dataSource(dataSource).locations("classpath:db/migration");
        if (targetVersion != null) {
            configuration.target(targetVersion);
        }
        configuration.load().migrate();
    }
}
