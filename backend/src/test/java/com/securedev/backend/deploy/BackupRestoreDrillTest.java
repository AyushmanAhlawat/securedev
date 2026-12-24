package com.securedev.backend.deploy;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * J4.5 restore drill, automated: a scratch MySQL (the approved image) gets the real schema (Flyway) and rows; the
 * backup script runs as the dedicated backup user (exactly the grants of mysql-backup-user.sql), the restore script
 * puts everything into an empty database and folder, and both must match. With the real age installed the files
 * are really encrypted; without it a stand-in "age" on PATH checks only that both scripts call it correctly
 * (docs/deploy-checklist.md runs the drill with real age on the server).
 */
@EnabledIf("com.securedev.backend.deploy.BackupRestoreDrillTest#dockerAndMysqlClientsAvailable")
class BackupRestoreDrillTest {

    private static final Path DEPLOY_BACKUP = Path.of("..", "deploy", "backup").toAbsolutePath().normalize();

    private static ScratchMysql mysql;
    private static int port;
    private static String rootPassword;
    private static Path work;

    static boolean dockerAndMysqlClientsAvailable() {
        return onPath("mysqldump") && onPath("mysql") && ScratchMysql.imageAvailable();
    }

    @BeforeAll
    static void scratchMysql() throws Exception {
        work = Files.createTempDirectory("securedev-itest-drill").toRealPath();
        mysql = ScratchMysql.start("secureDev", "restored");
        port = mysql.port();
        rootPassword = mysql.rootPassword();
        try (Connection root = root(""); Statement statement = root.createStatement()) {
            // mysql-backup-user.sql, with '%' instead of 'localhost' (the test connects through Docker's port).
            String grants = Files.readString(DEPLOY_BACKUP.resolve("mysql-backup-user.sql"))
                    .replace("'localhost'", "'%'").replace("replace-with-a-generated-password", rootPassword + "b");
            String withoutComments = String.join("\n", grants.lines().filter(line -> !line.startsWith("--")).toList());
            for (String sql : withoutComments.split(";")) {
                if (!sql.isBlank()) {
                    statement.execute(sql.trim());
                }
            }
        }
    }

    @AfterAll
    static void removeMysql() throws IOException {
        if (mysql != null) {
            mysql.close();
        }
        if (work != null) {
            FileSystemUtils.deleteRecursively(work);
        }
    }

    @Test
    void aBackupRestoresIntoAnEmptyDatabaseAndFolderExactly() throws Exception {
        Flyway.configure().dataSource(url("secureDev"), "root", rootPassword).locations("classpath:db/migration").load().migrate();
        try (Connection connection = root("secureDev"); Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO companies (slug, name, company_status, created_at) VALUES ('drill', 'Drill Ltd', 'ACTIVE', NOW(6))");
        }
        Path dataRoot = Files.createDirectories(work.resolve("server"));
        Files.createDirectories(dataRoot.resolve("data/1/git-mirrors/project-1.git"));
        Files.writeString(dataRoot.resolve("data/1/git-mirrors/project-1.git/HEAD"), "ref: refs/heads/main\n");
        Files.createDirectories(dataRoot.resolve("data/1/git-workspace-stores/ws-1.git"));
        Files.writeString(dataRoot.resolve("data/1/git-workspace-stores/ws-1.git/config"), "[core]\n");
        Files.createDirectories(dataRoot.resolve("data/1/service-data/mongo"));
        Files.writeString(dataRoot.resolve("data/1/service-data/mongo/dev.db"), "dev data");
        Files.createDirectories(dataRoot.resolve("data/1/workspaces/ws-1"));
        Files.writeString(dataRoot.resolve("data/1/workspaces/ws-1/README.md"), "work tree");

        Path backupUserFile = defaultsFile("backup.cnf", "securedev_backup", rootPassword + "b");
        assertThrows(SQLException.class, () -> {
            try (Connection backupUser = DriverManager.getConnection(url("secureDev"), "securedev_backup", rootPassword + "b");
                 Statement statement = backupUser.createStatement()) {
                statement.execute("DELETE FROM companies");
            }
        }, "the backup user cannot write");

        Path bin = Files.createDirectories(work.resolve("bin"));
        Path recipients = work.resolve("recipients.txt");
        Path identity = work.resolve("identity.txt");
        boolean realAge = onPath("age") && onPath("age-keygen");
        if (realAge) {
            run(List.of("age-keygen", "-o", identity.toString()), Map.of(), work);
            String publicKey = Files.readAllLines(identity).stream().filter(line -> line.startsWith("# public key: "))
                    .findFirst().orElseThrow().substring("# public key: ".length());
            Files.writeString(recipients, publicKey + "\n");
        } else {
            standInAge(bin);
            Files.writeString(recipients, "age1standin\n");
            Files.writeString(identity, "AGE-SECRET-KEY-STANDIN\n");
        }

        Path backups = work.resolve("backups");
        Path config = Files.writeString(work.resolve("backup.env"), String.join("\n",
                "BACKUP_DIR=" + backups, "MYSQL_DEFAULTS_FILE=" + backupUserFile, "MYSQL_DATABASE=secureDev",
                "DATA_ROOT=" + dataRoot, "AGE_RECIPIENTS_FILE=" + recipients, "") );
        Map<String, String> environment = Map.of("SECUREDEV_BACKUP_CONFIG", config.toString(),
                "PATH", bin + ":" + System.getenv("PATH"));
        String backupOutput = run(List.of("bash", DEPLOY_BACKUP.resolve("securedev-backup.sh").toString()), environment, work);
        assertTrue(backupOutput.contains("securedev-backup: wrote securedev-"), backupOutput);
        List<Path> files;
        try (var listing = Files.list(backups)) {
            files = listing.sorted().toList();
        }
        assertEquals(3, files.size(), files.toString());
        String stamp = files.getFirst().getFileName().toString().substring("securedev-".length(), "securedev-".length() + 15);
        Path dump = backups.resolve("securedev-" + stamp + ".sql.gz.age");
        assertFalse(new String(Files.readAllBytes(dump), StandardCharsets.ISO_8859_1).contains("Drill Ltd"), "never plain text");
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dump)));

        Path restoredRoot = work.resolve("restored");
        Path rootFile = defaultsFile("root.cnf", "root", rootPassword);
        String restoreOutput = run(List.of("bash", DEPLOY_BACKUP.resolve("securedev-restore.sh").toString(), backups.toString(),
                stamp, identity.toString(), rootFile.toString(), "restored", restoredRoot.toString()), environment, work);
        assertTrue(restoreOutput.contains("securedev-restore: restored"), restoreOutput);

        assertEquals(tableChecksums("secureDev"), tableChecksums("restored"), "every table, row for row");
        assertEquals("ref: refs/heads/main\n", Files.readString(restoredRoot.resolve("data/1/git-mirrors/project-1.git/HEAD")));
        assertTrue(Files.isRegularFile(restoredRoot.resolve("data/1/git-workspace-stores/ws-1.git/config")));
        assertFalse(Files.exists(restoredRoot.resolve("data/1/service-data")), "dev service data is not backed up");
        assertFalse(Files.exists(restoredRoot.resolve("data/1/workspaces")), "work trees only with INCLUDE_WORKSPACES=1");

        // A second restore into the same (now full) targets is refused, and a damaged file is noticed first.
        assertNotEquals(0, exitCode(List.of("bash", DEPLOY_BACKUP.resolve("securedev-restore.sh").toString(), backups.toString(),
                stamp, identity.toString(), rootFile.toString(), "restored", work.resolve("other").toString()), environment));
        Files.write(dump, new byte[] {1, 2, 3}, java.nio.file.StandardOpenOption.APPEND);
        assertNotEquals(0, exitCode(List.of("bash", DEPLOY_BACKUP.resolve("securedev-restore.sh").toString(), backups.toString(),
                stamp, identity.toString(), rootFile.toString(), "restored", work.resolve("third").toString()), environment));
    }

    /** "CHECKSUM TABLE" of every table of {@code database}, by table name. */
    private static Map<String, Long> tableChecksums(String database) throws SQLException {
        Map<String, Long> checksums = new java.util.TreeMap<>();
        try (Connection connection = root(database); Statement statement = connection.createStatement()) {
            List<String> tables = new ArrayList<>();
            try (ResultSet resultSet = statement.executeQuery("SHOW TABLES")) {
                while (resultSet.next()) {
                    tables.add(resultSet.getString(1));
                }
            }
            for (String table : tables) {
                try (ResultSet resultSet = statement.executeQuery("CHECKSUM TABLE `" + table + "`")) {
                    resultSet.next();
                    checksums.put(table, resultSet.getLong(2));
                }
            }
        }
        assertTrue(checksums.size() > 20, "the real schema");
        return checksums;
    }

    /** Stand-in when age is not installed: "encrypts" by prefixing a marker that only "age -d -i <identity>" removes. */
    private static void standInAge(Path bin) throws IOException {
        Path age = bin.resolve("age");
        Files.writeString(age, """
                #!/usr/bin/env bash
                set -euo pipefail
                if [ "$1" = "-R" ] && [ -s "$2" ] && [ "$3" = "-o" ]; then
                  { printf 'STANDIN-AGE\\n'; gzip -c; } > "$4"; exit 0
                fi
                if [ "$1" = "-d" ] && [ "$2" = "-i" ] && [ -s "$3" ]; then
                  { IFS= read -r marker; [ "$marker" = "STANDIN-AGE" ] || exit 1; gunzip -c; } < "$4"; exit 0
                fi
                echo "unexpected age arguments" >&2; exit 2
                """);
        Files.setPosixFilePermissions(age, PosixFilePermissions.fromString("rwx------"));
    }

    private static Path defaultsFile(String name, String user, String password) throws IOException {
        Path file = work.resolve(name);
        Files.writeString(file, "[client]\nhost=127.0.0.1\nport=" + port + "\nuser=" + user + "\npassword=" + password + "\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        return file;
    }

    private static String run(List<String> command, Map<String, String> environment, Path directory) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true);
        builder.environment().putAll(environment);
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(process.waitFor(5, TimeUnit.MINUTES));
        assertEquals(0, process.exitValue(), output);
        return output;
    }

    private static int exitCode(List<String> command, Map<String, String> environment) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().putAll(environment);
        Process process = builder.start();
        process.getInputStream().readAllBytes();
        assertTrue(process.waitFor(5, TimeUnit.MINUTES));
        return process.exitValue();
    }

    private static boolean onPath(String tool) {
        for (String folder : System.getenv("PATH").split(":")) {
            if (Files.isExecutable(Path.of(folder, tool))) {
                return true;
            }
        }
        return false;
    }

    private static String url(String database) {
        return mysql.url(database);
    }

    private static Connection root(String database) throws SQLException {
        return mysql.root(database);
    }
}
