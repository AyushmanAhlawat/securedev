package com.securedev.backend.company;

import com.securedev.backend.git.LocalGitTestRepository;
import com.securedev.backend.git.WorkspaceGitLocation;
import com.securedev.backend.packages.PackageRequestLogImporter;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.terminal.WorkspaceContainerIdleReaper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Feature O1 (O1-B2, O1-B3): the real start-up runners and jobs, as on a live restart, against the data of an
 * installation from before Feature O (company "dm-infotech", loaded by a test-only Flyway fixture before the app
 * starts) — the one-time folder migration, the package proxies (shared: system audit), the node_modules exclude,
 * interrupted setup runs and preparations — then the scheduled jobs on a thread without a request (reaper, package
 * log). Docker is the fake runtime; every folder is in this test's temp folder.
 */
@SpringBootTest(properties = {
        "securedev.storage.legacy-folder-migration=true",
        "securedev.packages.enabled=true",
        "spring.flyway.locations=classpath:db/migration,classpath:db/startup-fixture"})
class StartupJobsTest {

    private static final Long COMPANY_ID = 1L;
    private static final Path TEST_ROOT = legacyInstallation();

    @TestConfiguration
    static class FakeDocker {
        @Bean
        @Primary
        FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime() {
            return new FakeWorkspaceContainerRuntime();
        }
    }

    @DynamicPropertySource
    static void legacyRootsAndCompanyFolders(DynamicPropertyRegistry registry) {
        registry.add("securedev.storage.data-root-directory", () -> TEST_ROOT.resolve("data").toString());
        registry.add("securedev.git.workspace-root-directory", () -> legacy("workspaces").toString());
        registry.add("securedev.runtime.workspace-root-directory", () -> legacy("workspaces").toString());
        registry.add("securedev.git.workspace-store-root-directory", () -> legacy("git-workspace-stores").toString());
        registry.add("securedev.git.mirror-root-directory", () -> legacy("git-mirrors").toString());
        registry.add("securedev.runtime.workspace-cache-root-directory", () -> legacy("workspace-caches").toString());
        registry.add("securedev.project-services.service-data-root-directory", () -> legacy("service-data").toString());
        registry.add("securedev.packages.storage-root-directory", () -> TEST_ROOT.resolve("package-store").toString());
        registry.add("spring.flyway.placeholders.legacyWorkspaces", () -> legacy("workspaces").toString());
    }

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private WorkspaceContainerIdleReaper workspaceContainerIdleReaper;
    @Autowired private PackageRequestLogImporter packageRequestLogImporter;

    /** Before the app starts: the old folders of ws-startup1 (a real git store without the node_modules exclude). */
    private static Path legacyInstallation() {
        try {
            Path testRoot = Files.createTempDirectory("securedev-startup-jobs-test").toRealPath();
            LocalGitTestRepository remote = new LocalGitTestRepository(testRoot.resolve("remote"), "acme/startup",
                    testRoot.resolve("author"));
            remote.pushFile("src/App.java", "class App {}\n");
            WorkspaceGitLocation legacyLocation = new WorkspaceGitLocation(
                    testRoot.resolve("legacy/git-workspace-stores/ws-startup1.git"),
                    testRoot.resolve("legacy/workspaces/ws-startup1"));
            LocalGitTestRepository.workspaceGitServiceForRemote(testRoot.resolve("remote").toUri().toString())
                    .cloneWorkspaceFromMirror(remote.bareRepositoryPath(), "main", "acme/startup", legacyLocation, null);
            Path exclude = legacyLocation.gitStorePath().resolve("info/exclude");
            if (Files.exists(exclude)) {
                try (Stream<String> lines = Files.lines(exclude)) {
                    Files.writeString(exclude, lines.filter(line -> !line.contains("node_modules"))
                            .collect(Collectors.joining("\n", "", "\n")));
                }
            }
            Files.createDirectories(testRoot.resolve("legacy/git-mirrors/1.git"));
            Files.createDirectories(testRoot.resolve("legacy/workspace-caches/ws-startup1"));
            Files.createDirectories(testRoot.resolve("legacy/service-data/ws-startup1/db"));
            return testRoot;
        } catch (IOException setupFailure) {
            throw new UncheckedIOException(setupFailure);
        }
    }

    private static Path legacy(String kind) {
        return TEST_ROOT.resolve("legacy").resolve(kind);
    }

    @AfterAll
    static void deleteTestRoot() throws IOException {
        FileSystemUtils.deleteRecursively(TEST_ROOT);
    }

    @Test
    void startupJobsRunInTheRightCompanyOrAsSystemJobs() throws Exception {
        Path company = TEST_ROOT.resolve("data").resolve(String.valueOf(COMPANY_ID));

        // The folder migration moved everything and repaired the row; the old container was removed and audited.
        assertTrue(Files.isRegularFile(company.resolve("workspaces/ws-startup1/src/App.java")));
        for (String moved : List.of("git-workspace-stores/ws-startup1.git", "git-mirrors/1.git",
                "workspace-caches/ws-startup1", "service-data/ws-startup1/db")) {
            assertTrue(Files.isDirectory(company.resolve(moved)), moved);
        }
        try (Stream<Path> leftovers = Files.list(legacy("workspaces"))) {
            assertEquals(0, leftovers.count(), "nothing left at the old root");
        }
        assertEquals(company.resolve("workspaces/ws-startup1").toString(), jdbcTemplate.queryForObject(
                "SELECT workspace_directory_path FROM workspaces WHERE workspace_id = 'ws-startup1'", String.class));
        assertEquals(List.of("ws-startup1: removed (workspace folders moved to the company folder)"),
                companyAudits("WORKSPACE_CONTAINER_STOPPED"));

        // O1-B3: the node_modules exclude found the moved store in its company.
        assertTrue(Files.readString(company.resolve("git-workspace-stores/ws-startup1.git/info/exclude"))
                .contains("node_modules/"));

        // Interrupted work from before the restart, finished in the workspace's company.
        assertEquals("FAILED", jdbcTemplate.queryForObject(
                "SELECT run_state FROM workspace_setup_runs WHERE workspace_id = 'ws-startup1'", String.class));
        assertEquals(1, companyAudits("WORKSPACE_SETUP_FAILED").size());
        assertEquals("FAILED", jdbcTemplate.queryForObject(
                "SELECT status FROM workspaces WHERE workspace_id = 'ws-startup2'", String.class));

        // O1-B2: the shared package proxies started on their own thread and are audited as system events.
        long deadline = System.nanoTime() + 15_000_000_000L;
        while (systemAudits("PACKAGE_PROXY_STARTED").size() < 2 && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
        assertEquals(List.of("npm-proxy (securedev-npm-proxy:1)", "package-gateway (securedev-package-gateway:1)"),
                systemAudits("PACKAGE_PROXY_STARTED").stream().sorted().toList());

        // Scheduled jobs, on a thread without a request like the scheduler's: a container gone while SecureDev was
        // down is recorded in its company; the package log importer works across companies.
        jdbcTemplate.update("INSERT INTO workspace_containers (workspace_id, company_id, container_id, created_at, "
                + "last_activity_at, spec_fingerprint, state, shared_project_id) VALUES ('ws-startup1', 1, "
                + "'container-gone', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'fp', 'RUNNING', 1)");
        try (ExecutorService scheduler = Executors.newSingleThreadExecutor()) {
            scheduler.submit(() -> {
                workspaceContainerIdleReaper.reapIdleWorkspaceContainers();
                packageRequestLogImporter.importGatewayAccessLog();
                packageRequestLogImporter.deleteExpiredPackageRequests();
                return null;
            }).get();
        }
        assertEquals("STOPPED", jdbcTemplate.queryForObject(
                "SELECT state FROM workspace_containers WHERE workspace_id = 'ws-startup1'", String.class));
        assertTrue(companyAudits("WORKSPACE_CONTAINER_STOPPED").contains("ws-startup1: removed outside SecureDev"));
        assertFalse(jdbcTemplate.queryForList("SELECT company_id FROM audit_events WHERE audit_event_type "
                + "NOT IN ('PACKAGE_PROXY_STARTED', 'PACKAGE_PROXY_UNHEALTHY')", Long.class).contains(null),
                "only the shared proxies write system events");
    }

    private List<String> companyAudits(String auditEventType) {
        return jdbcTemplate.queryForList("SELECT audit_target_description FROM audit_events "
                + "WHERE audit_event_type = ? AND company_id = ? ORDER BY audit_event_id", String.class,
                auditEventType, COMPANY_ID);
    }

    private List<String> systemAudits(String auditEventType) {
        return jdbcTemplate.queryForList("SELECT audit_target_description FROM audit_events "
                + "WHERE audit_event_type = ? AND company_id IS NULL", String.class, auditEventType);
    }
}
