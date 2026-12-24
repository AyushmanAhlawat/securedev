package com.securedev.backend.message;

import com.securedev.backend.deploy.ScratchMysql;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Feature M, V13 on H2 and on MySQL (the approved image): announcements become project-channel messages (BREAKING →
 * IMPORTANT, others INFO, author and time kept), they leave the notifications (updates stay), WARNING alerts become
 * IMPORTANT and keep their rows, custom roles get the DEVELOPER rank.
 */
class MessagesMigrationTest {

    @Test
    void onH2() {
        // One connection for the whole test: H2 2.4 breaks a CHECK once the connection that created it is closed.
        org.springframework.jdbc.datasource.SingleConnectionDataSource dataSource =
                new org.springframework.jdbc.datasource.SingleConnectionDataSource("jdbc:h2:mem:m13_"
                        + UUID.randomUUID().toString().replace("-", "") + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "", true);
        try {
            migrateAndCheck(dataSource);
        } finally {
            dataSource.destroy();
        }
    }

    @Test
    @EnabledIf("com.securedev.backend.deploy.ScratchMysql#imageAvailable")
    void onMysql() throws Exception {
        try (ScratchMysql mysql = ScratchMysql.start("secureDev")) {
            migrateAndCheck(new DriverManagerDataSource(mysql.url("secureDev"), "root", mysql.rootPassword()));
        }
    }

    private static void migrateAndCheck(DataSource dataSource) {
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").target("12").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO companies (company_id, name, slug, company_status, created_at) "
                + "VALUES (5, 'M Ltd', 'm-ltd', 'ACTIVE', CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO user_accounts (user_account_id, company_id, email, user_status, company_role, created_at, "
                + "last_login_at) VALUES (51, 5, 'o@example.com', 'ACTIVE', 'OWNER', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO shared_projects (shared_project_id, company_id, github_repo_owner, github_repo_name, "
                + "default_branch_name, owner_user_account_id, created_at, shared_project_status) "
                + "VALUES (61, 5, 'acme', 'app', 'main', 51, CURRENT_TIMESTAMP, 'ACTIVE')");
        jdbc.update("INSERT INTO project_notifications (project_notification_id, company_id, shared_project_id, "
                + "notification_type, title, body, category, created_by_user_account_id, created_at) VALUES "
                + "(71, 5, 61, 'ANNOUNCEMENT', 'Freeze', 'No merges Friday', 'BREAKING', 51, '2026-12-01 10:00:00'), "
                + "(72, 5, 61, 'ANNOUNCEMENT', 'v2', 'Released', 'RELEASE', 51, '2026-12-02 10:00:00')");
        jdbc.update("INSERT INTO project_notifications (project_notification_id, company_id, shared_project_id, "
                + "notification_type, title, new_commit_id, created_at) VALUES "
                + "(73, 5, 61, 'MAIN_UPDATED', 'main moved', '" + "d".repeat(40) + "', CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO user_alerts (company_id, recipient_user_account_id, alert_type, severity, title, created_at) "
                + "VALUES (5, 51, 'SETUP_FAILED', 'WARNING', 'Setup failed', CURRENT_TIMESTAMP), "
                + "(5, 51, 'SESSION_NEW', 'INFO', 'New sign-in', CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO company_roles (company_role_id, company_id, role_name, created_at, updated_at) "
                + "VALUES (81, 5, 'Auditor', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");

        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();

        assertEquals(List.of("Freeze|No merges Friday|IMPORTANT|PROJECT|61|51", "v2|Released|INFO|PROJECT|61|51"),
                jdbc.queryForList("SELECT CONCAT(subject, '|', body, '|', message_level, '|', audience_kind, '|', "
                        + "shared_project_id, '|', sender_user_account_id) FROM messages WHERE company_id = 5 "
                        + "ORDER BY message_id", String.class));
        assertEquals(List.of("2026-12-01", "2026-12-02"), jdbc.queryForList(
                "SELECT created_at FROM messages ORDER BY message_id", java.sql.Timestamp.class).stream()
                .map(time -> time.toLocalDateTime().toLocalDate().toString()).toList());
        assertEquals(List.of("MAIN_UPDATED"), jdbc.queryForList(
                "SELECT notification_type FROM project_notifications", String.class));
        assertEquals(List.of("IMPORTANT|Setup failed", "INFO|New sign-in"), jdbc.queryForList(
                "SELECT CONCAT(severity, '|', title) FROM user_alerts WHERE message_id IS NULL ORDER BY alert_id", String.class));
        assertThrows(Exception.class, () -> jdbc.update("INSERT INTO user_alerts (company_id, recipient_user_account_id, "
                + "alert_type, severity, title, created_at) VALUES (5, 51, 'X', 'WARNING', 'x', CURRENT_TIMESTAMP)"));
        assertEquals(List.of("DEVELOPER"), jdbc.queryForList("SELECT role_rank FROM company_roles", String.class));
        assertThrows(Exception.class, () -> jdbc.update("UPDATE company_roles SET role_rank = 'OWNER'"));
        // A deleted message takes its inbox rows with it; a deleted project its channel.
        jdbc.update("INSERT INTO user_alerts (company_id, recipient_user_account_id, alert_type, severity, title, "
                + "created_at, message_id) SELECT 5, 51, 'MESSAGE', 'INFO', subject, created_at, message_id FROM messages");
        jdbc.update("DELETE FROM messages WHERE subject = 'v2'");
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user_alerts WHERE message_id IS NOT NULL", Integer.class));
    }
}
