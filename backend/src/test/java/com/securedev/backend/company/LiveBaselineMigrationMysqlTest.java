package com.securedev.backend.company;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Feature O1, the path the live database takes: a MySQL database with today's schema and rows but no Flyway history
 * starts the app with the Flyway settings of the main application.properties. V1 must only be marked (BASELINE),
 * V2 and V3 must run, and Hibernate must validate the result. Runs only against a scratch database:
 * -Dsecuredev.test.mysql-url=... -Dsecuredev.test.mysql-user=... -Dsecuredev.test.mysql-password=...
 * -Dsecuredev.test.live-schema=&lt;SHOW CREATE TABLE output of the live database&gt;
 */
@SpringBootTest
@EnabledIfSystemProperty(named = "securedev.test.live-schema", matches = ".+")
class LiveBaselineMigrationMysqlTest {

    private static final String URL = System.getProperty("securedev.test.mysql-url");
    private static final String USER = System.getProperty("securedev.test.mysql-user");
    private static final String PASSWORD = System.getProperty("securedev.test.mysql-password");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void scratchDatabaseWithTheMainFlywaySettings(DynamicPropertyRegistry registry) throws IOException {
        Properties mainProperties = new Properties();
        try (InputStream mainFile = Files.newInputStream(Path.of("src/main/resources/application.properties"))) {
            mainProperties.load(mainFile);
        }
        assertEquals("true", mainProperties.getProperty("spring.flyway.baseline-on-migrate"));
        assertEquals("1", mainProperties.getProperty("spring.flyway.baseline-version"));
        assertEquals("validate", mainProperties.getProperty("spring.jpa.hibernate.ddl-auto"));
        registry.add("spring.datasource.url", () -> URL);
        registry.add("spring.datasource.username", () -> USER);
        registry.add("spring.datasource.password", () -> PASSWORD);
        registry.add("spring.flyway.baseline-on-migrate",
                () -> mainProperties.getProperty("spring.flyway.baseline-on-migrate"));
        registry.add("spring.flyway.baseline-version", () -> mainProperties.getProperty("spring.flyway.baseline-version"));
    }

    /** Before the app starts: an empty database, then the live schema and live-shaped rows, no flyway_schema_history. */
    @BeforeAll
    static void liveShapedDatabase() throws Exception {
        try (Connection connection = DriverManager.getConnection(URL, USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            String database = connection.getCatalog();
            statement.execute("DROP DATABASE `" + database + "`");
            statement.execute("CREATE DATABASE `" + database + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
            statement.execute("USE `" + database + "`");
            statement.execute("SET FOREIGN_KEY_CHECKS = 0");
            String liveSchema = Files.readString(Path.of(System.getProperty("securedev.test.live-schema")));
            for (String createTable : liveSchema.split("\n;\n")) {
                if (!createTable.isBlank()) {
                    statement.execute(createTable.replaceAll(" AUTO_INCREMENT=\\d+", ""));
                }
            }
            statement.execute("SET FOREIGN_KEY_CHECKS = 1");
        } catch (SQLException setupFailure) {
            throw new IllegalStateException("scratch database not prepared: " + setupFailure.getMessage());
        }
        SchemaMigrationTest.insertLiveShapedRows(new JdbcTemplate(new SingleConnectionDataSource(URL, USER, PASSWORD,
                true)));
    }

    @Test
    void v1IsOnlyMarkedAndV2AndV3Run() {
        List<String> history = jdbcTemplate.queryForList(
                "SELECT CONCAT(version, ' ', type, ' ', success) FROM flyway_schema_history ORDER BY installed_rank",
                String.class);
        assertEquals(List.of("1 BASELINE 1", "2 SQL 1", "3 SQL 1", "4 SQL 1", "5 SQL 1", "6 SQL 1", "7 SQL 1", "8 SQL 1", "9 SQL 1", "10 SQL 1", "11 SQL 1"), history);
        assertEquals(List.of("DM Infotech"), jdbcTemplate.queryForList("SELECT name FROM companies", String.class));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_accounts WHERE company_id IS NULL OR user_status <> 'INVITED'", Integer.class));
        assertTrue(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM workspace_service_failures", Integer.class) >= 0);
        System.out.println("O1 baseline path: flyway_schema_history = " + history);
    }
}
