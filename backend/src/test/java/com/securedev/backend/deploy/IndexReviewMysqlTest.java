package com.securedev.backend.deploy;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


/**
 * J5.5: EXPLAIN of the hot queries on the real schema (every migration, MySQL of the approved image) with tables
 * seeded to a production-like size: each query reads through an index (no full table or full index scan), and the
 * paged ones need no filesort.
 * The SQL mirrors the repositories' queries (Hibernate's own SQL has the same WHERE/ORDER BY).
 */
@EnabledIf("com.securedev.backend.deploy.ScratchMysql#imageAvailable")
class IndexReviewMysqlTest {

    private static final int COMPANIES = 20;
    private static final int USERS = 500;
    private static final int PROJECTS = 200;
    private static final int WORKSPACES = 1000;
    private static final Pattern FIRST_LITERAL = Pattern.compile("'([A-Z_]+)'");

    private static ScratchMysql mysql;

    @BeforeAll
    static void seededSchema() throws Exception {
        mysql = ScratchMysql.start("secureDev");
        Flyway.configure().dataSource(mysql.url("secureDev"), "root", mysql.rootPassword())
                .locations("classpath:db/migration").load().migrate();
        try (Connection connection = mysql.root("secureDev"); Statement statement = connection.createStatement()) {
            statement.execute("SET SESSION cte_max_recursion_depth = 1000000");
            statement.execute("SET FOREIGN_KEY_CHECKS = 0");
            seed(connection, "audit_events", 300_000, Map.of("audit_event_type", "ELT(1 + n % 4, 'FILE_SAVED', "
                    + "'COMMIT_CREATED', 'BRANCH_PUSHED', 'LOGIN_SUCCEEDED')", "occurred_at", "NOW(6) - INTERVAL n SECOND"));
            // Heavy users, as in a real company: project 7's channel (company 7), member 9's sent messages and the
            // conversation 9:12 (company 9) each hold ~20,000 rows; the rest is spread thin.
            seed(connection, "messages", 100_000, Map.of(
                    "company_id", "IF(n % 5 = 0, 7, IF(n % 5 IN (1, 2), 9, 1 + n % 20))",
                    "shared_project_id", "IF(n % 5 = 0, 7, 1 + n % 200)",
                    "sender_user_account_id", "IF(n % 5 = 1, 9, 1 + n % 500)",
                    "message_level", "ELT(1 + n % 3, 'INFO', 'IMPORTANT', 'CRITICAL')",
                    "audience_kind", "IF(n % 5 = 0, 'PROJECT', ELT(1 + n % 3, 'PROJECT', 'USERS', 'COMPANY'))",
                    "direct_key", "IF(n % 5 = 2, '9:12', CONCAT(1 + n % 50, ':', 51 + n % 40))",
                    "created_at", "NOW(6) - INTERVAL n SECOND"));
            // Member 9 (company 9) has a big inbox (~20,000 rows), as an active member after months of use.
            seed(connection, "user_alerts", 100_000, Map.of("company_id", "IF(n % 5 = 0, 9, 1 + n % 20)",
                    "recipient_user_account_id", "IF(n % 5 = 0, 9, 1 + n % 500)",
                    "severity", "ELT(1 + n % 3, 'INFO', 'IMPORTANT', 'CRITICAL')", "created_at", "NOW(6) - INTERVAL n SECOND",
                    "read_at", "IF(n % 3 = 0, NULL, NOW(6))"));
            seed(connection, "workspace_package_requests", 100_000, Map.of("package_name", "CONCAT('pkg-', n)",
                    "last_seen_at", "NOW(6) - INTERVAL n SECOND"));
            seed(connection, "workspace_test_runs", 50_000, Map.of("commit_sha", "LEFT(SHA2(n % 5000, 256), 40)"));
            seed(connection, "user_sessions", 20_000, Map.of("revoked_at",
                    "IF(n % 2 = 0, NULL, NOW(6))", "last_seen_at", "NOW(6) - INTERVAL n SECOND"));
            seed(connection, "workspace_view_states", 20_000, Map.of("workspace_id", "CONCAT('ws-', n % " + WORKSPACES + ")",
                    "user_account_id", "1 + FLOOR(n / " + WORKSPACES + ")"));
            for (String table : List.of("audit_events", "user_alerts", "messages", "workspace_package_requests", "workspace_test_runs",
                    "user_sessions", "workspace_view_states")) {
                statement.execute("ANALYZE TABLE " + table);
            }
        }
    }

    @AfterAll
    static void removeMysql() {
        if (mysql != null) {
            mysql.close();
        }
    }

    private final List<String> problems = new ArrayList<>();

    @Test
    void theHotQueriesReadThroughAnIndex() throws SQLException {
        String types = "('FILE_SAVED', 'COMMIT_CREATED', 'BRANCH_PUSHED')";
        // Audit: project page, Home "mine", Home "team", retention.
        usesIndex("audit_events", "SELECT * FROM audit_events WHERE company_id = 3 AND shared_project_id = 7 "
                + "ORDER BY occurred_at DESC LIMIT 50", true);
        usesIndex("audit_events", "SELECT * FROM audit_events WHERE company_id = 3 AND actor_user_account_id = 9 "
                + "AND audit_event_type IN " + types + " AND audit_event_id < 250000 ORDER BY audit_event_id DESC LIMIT 11", true);
        usesIndex("audit_events", "SELECT * FROM audit_events WHERE company_id = 3 AND shared_project_id IN (7, 27, 47) "
                + "AND audit_event_type IN " + types + " AND audit_event_id < 250000 ORDER BY audit_event_id DESC LIMIT 11", false);
        // Feature M: the inbox (all and per tab), unread counts per level, the project channel, sent, a conversation.
        usesIndex("user_alerts", "SELECT * FROM user_alerts WHERE company_id = 9 AND recipient_user_account_id = 9 "
                + "AND alert_id < 90000 AND severity IN ('IMPORTANT') ORDER BY alert_id DESC LIMIT 11", true);
        usesIndex("user_alerts", "SELECT severity, COUNT(*) FROM user_alerts WHERE company_id = 9 "
                + "AND recipient_user_account_id = 9 AND read_at IS NULL GROUP BY severity", false);
        usesIndex("messages", "SELECT * FROM messages WHERE company_id = 7 AND shared_project_id = 7 "
                + "AND audience_kind = 'PROJECT' AND message_id < 90000 ORDER BY message_id DESC LIMIT 11", true);
        usesIndex("messages", "SELECT * FROM messages WHERE company_id = 9 AND sender_user_account_id = 9 "
                + "AND message_id < 90000 ORDER BY message_id DESC LIMIT 11", true);
        usesIndex("messages", "SELECT * FROM messages WHERE company_id = 9 AND direct_key = '9:12' "
                + "AND message_id < 90000 ORDER BY message_id DESC LIMIT 11", true);
        usesIndex("audit_events", "SELECT audit_event_id FROM audit_events WHERE occurred_at < NOW(6) - INTERVAL 3 DAY", false);
        // Alerts: page, unread count, retention. (Seed: recipient r belongs to company r % 20, so 9 is in company 9.)
        usesIndex("user_alerts", "SELECT * FROM user_alerts WHERE company_id = 9 AND recipient_user_account_id = 9 "
                + "AND alert_id < 90000 AND severity IN ('INFO', 'IMPORTANT', 'CRITICAL') ORDER BY alert_id DESC LIMIT 50", true);
        usesIndex("user_alerts", "SELECT COUNT(*) FROM user_alerts WHERE company_id = 9 AND recipient_user_account_id = 9 "
                + "AND read_at IS NULL", false);
        usesIndex("user_alerts", "SELECT alert_id FROM user_alerts WHERE created_at < NOW(6) - INTERVAL 1 DAY", false);
        // Package requests: project list, retention (every minute).
        usesIndex("workspace_package_requests", "SELECT * FROM workspace_package_requests WHERE company_id = 3 "
                + "AND shared_project_id = 7 ORDER BY last_seen_at DESC LIMIT 100", true);
        usesIndex("workspace_package_requests", "SELECT workspace_package_request_id FROM workspace_package_requests "
                + "WHERE last_seen_at < NOW(6) - INTERVAL 1 DAY", false);
        // Test runs: a workspace's runs, the gate's run for a commit.
        usesIndex("workspace_test_runs", "SELECT * FROM workspace_test_runs WHERE company_id = 3 AND workspace_id = 'ws-7' "
                + "ORDER BY workspace_test_run_id DESC LIMIT 20", true);
        usesIndex("workspace_test_runs", "SELECT * FROM workspace_test_runs WHERE company_id = 3 AND workspace_id = 'ws-7' "
                + "AND commit_sha = LEFT(SHA2(7, 256), 40) ORDER BY workspace_test_run_id DESC LIMIT 1", true);
        // Sessions (every request) and view state (every workspace open).
        String sessionId;
        try (Connection connection = mysql.root("secureDev"); Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("SELECT user_session_id FROM user_sessions WHERE company_id = 3 LIMIT 1")) {
            row.next();
            sessionId = row.getString(1);
        }
        usesIndex("user_sessions", "SELECT * FROM user_sessions WHERE company_id = 3 AND user_session_id = '" + sessionId + "'", false);
        usesIndex("user_sessions", "SELECT * FROM user_sessions WHERE company_id = 3 AND user_account_id = 9 "
                + "AND revoked_at IS NULL ORDER BY last_seen_at DESC", false);
        usesIndex("workspace_view_states", "SELECT * FROM workspace_view_states WHERE company_id = 8 AND workspace_id = 'ws-7' "
                + "AND user_account_id = 9", false);
        org.junit.jupiter.api.Assertions.assertEquals(List.of(), problems);
    }

    /** The table's EXPLAIN row: a key, not a full scan, and (when asked) no filesort. */
    private void usesIndex(String table, String sql, boolean noFilesort) throws SQLException {
        try (Connection connection = mysql.root("secureDev"); Statement statement = connection.createStatement();
             ResultSet plan = statement.executeQuery("EXPLAIN FORMAT=TRADITIONAL " + sql)) {
            while (plan.next()) {
                if (!table.equals(plan.getString("table"))) {
                    continue;
                }
                String description = sql + " -> type=" + plan.getString("type") + " key=" + plan.getString("key")
                        + " extra=" + plan.getString("Extra");
                if (plan.getString("key") == null || "ALL".equals(plan.getString("type")) || "index".equals(plan.getString("type"))
                        || (noFilesort && String.valueOf(plan.getString("Extra")).contains("filesort"))) {
                    problems.add(description);
                }
                return;
            }
            throw new AssertionError("no plan row for " + table + ": " + sql);
        }
    }

    /**
     * {@code rows} rows into {@code table}: every NOT NULL column without a default gets a value by its type (ids
     * spread over the companies/users/projects/workspaces, a CHECK-constrained column its first allowed literal),
     * overridden by {@code expressions} (SQL over the row number n).
     */
    private static void seed(Connection connection, String table, int rows, Map<String, String> expressions) throws SQLException {
        Map<String, String> checks = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement(); ResultSet constraints = statement.executeQuery(
                "SELECT cc.CHECK_CLAUSE FROM information_schema.CHECK_CONSTRAINTS cc JOIN information_schema.TABLE_CONSTRAINTS tc "
                        + "ON tc.CONSTRAINT_NAME = cc.CONSTRAINT_NAME AND tc.CONSTRAINT_SCHEMA = cc.CONSTRAINT_SCHEMA "
                        + "WHERE tc.TABLE_SCHEMA = 'secureDev' AND tc.TABLE_NAME = '" + table + "'")) {
            while (constraints.next()) {
                String clause = constraints.getString(1);
                Matcher column = Pattern.compile("`([a-z_]+)`").matcher(clause);
                Matcher literal = FIRST_LITERAL.matcher(clause.replace("_utf8mb4", "").replace("\\", ""));
                if (column.find() && literal.find()) {
                    checks.putIfAbsent(column.group(1), "'" + literal.group(1) + "'");
                }
            }
        }
        List<String> columns = new ArrayList<>();
        List<String> values = new ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet columnRows = statement.executeQuery(
                "SELECT COLUMN_NAME, DATA_TYPE, IS_NULLABLE, COLUMN_DEFAULT, EXTRA, CHARACTER_MAXIMUM_LENGTH "
                        + "FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = 'secureDev' AND TABLE_NAME = '" + table
                        + "' ORDER BY ORDINAL_POSITION")) {
            while (columnRows.next()) {
                String name = columnRows.getString(1);
                if (columnRows.getString(5).contains("auto_increment")) {
                    continue;
                }
                String expression = expressions.get(name);
                if (expression == null && "NO".equals(columnRows.getString(3)) && columnRows.getString(4) == null) {
                    expression = checks.containsKey(name) ? checks.get(name)
                            : valueFor(name, columnRows.getString(2), columnRows.getLong(6));
                }
                if (expression == null && name.equals("company_id")) {
                    expression = valueFor(name, "bigint", 0);
                }
                if (expression != null) {
                    columns.add(name);
                    values.add(expression);
                }
            }
        }
        try (Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO " + table + " (" + String.join(", ", columns) + ") WITH RECURSIVE numbers (n) AS "
                    + "(SELECT 1 UNION ALL SELECT n + 1 FROM numbers WHERE n < " + rows + ") SELECT "
                    + String.join(", ", values) + " FROM numbers");
        }
    }

    private static String valueFor(String column, String type, long maxLength) {
        return switch (type) {
            case "bigint", "int", "smallint" -> switch (column) {
                case "company_id" -> "1 + n % " + COMPANIES;
                case "shared_project_id" -> "1 + n % " + PROJECTS;
                default -> column.endsWith("user_account_id") ? "1 + n % " + USERS : "n % 1000";
            };
            case "tinyint", "bit" -> "0";
            case "datetime", "timestamp" -> "NOW(6)";
            case "varchar", "char" -> column.equals("workspace_id") ? "CONCAT('ws-', n % " + WORKSPACES + ")"
                    : "LEFT(CONCAT('" + column + "-', n), " + Math.max(1, maxLength) + ")";
            case "text", "mediumtext", "longtext" -> "'x'";
            default -> throw new IllegalStateException("no seed value for " + column + " " + type);
        };
    }
}
