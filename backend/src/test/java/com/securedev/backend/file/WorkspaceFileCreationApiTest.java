package com.securedev.backend.file;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.git.LocalGitTestRepository;
import com.securedev.backend.git.WorkspaceGitLocation;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.workspace.Workspace;
import com.securedev.backend.workspace.WorkspaceRepository;
import com.securedev.backend.workspace.WorkspaceStatus;
import com.securedev.backend.workspace.WorkspaceStorageLocator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature C2 Part 1 end to end with real git (a local bare repo stands in for GitHub): create file / create folder
 * with exactly a save's rules, never overwriting, never through a link; ETag then If-Match save; commit flow.
 * Not transactional on purpose: the concurrent-create threads must see the committed project.
 */
@SpringBootTest
@AutoConfigureMockMvc
class WorkspaceFileCreationApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(985_000L);
    private static final Path TEST_ROOT_DIRECTORY = createTestRootDirectory();

    @TestConfiguration
    static class LocalRemoteGitConfiguration {
        @Bean
        @Primary
        WorkspaceGitService localRemoteWorkspaceGitService() {
            return LocalGitTestRepository.workspaceGitServiceForRemote(
                    TEST_ROOT_DIRECTORY.resolve("remote").toUri().toString().replaceAll("/?$", "/"));
        }
    }

    @DynamicPropertySource
    static void workspaceStorageRoots(DynamicPropertyRegistry dynamicPropertyRegistry) {
        dynamicPropertyRegistry.add("securedev.git.workspace-root-directory",
                () -> TEST_ROOT_DIRECTORY.resolve("workspaces").toString());
        dynamicPropertyRegistry.add("securedev.git.workspace-store-root-directory",
                () -> TEST_ROOT_DIRECTORY.resolve("git-workspace-stores").toString());
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private WorkspaceStorageLocator workspaceStorageLocator;
    @Autowired private UserAccountService userAccountService;
    @Autowired private SharedProjectRepository sharedProjectRepository;
    @Autowired private WorkspaceRepository workspaceRepository;
    @Autowired private WorkspaceGitService workspaceGitService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private com.securedev.backend.project.ProjectBuildFilesRepository projectBuildFilesRepository;

    @MockitoBean private CurrentUserProvider currentUserProvider;
    @MockitoBean private GithubAppClient githubAppClient;
    @MockitoBean private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private String uniqueSuffix;
    private UserAccount ownerUserAccount;
    private UserAccount memberUserAccount;
    private Long sharedProjectId;
    private LocalGitTestRepository remoteRepository;
    private String ownerWorkspaceId;
    private Path ownerWorkTree;
    private String memberWorkspaceId;
    private Path memberWorkTree;

    private static Path createTestRootDirectory() {
        try {
            return Files.createTempDirectory("securedev-create-file-test").toRealPath();
        } catch (IOException ioException) {
            throw new IllegalStateException(ioException);
        }
    }

    @AfterAll
    static void deleteTestRootDirectory() throws IOException {
        FileSystemUtils.deleteRecursively(TEST_ROOT_DIRECTORY);
    }

    @BeforeEach
    void projectWithOwnerAndFolderMemberWorkspaces() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = registerOwner("c2-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("c2-member-" + uniqueSuffix);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString())).thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");

        signInAs(ownerUserAccount);
        String repoName = "c2-repo-" + uniqueSuffix;
        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"c2-org\",\"githubRepoName\":\"" + repoName + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        remoteRepository = new LocalGitTestRepository(TEST_ROOT_DIRECTORY.resolve("remote"), "c2-org/" + repoName,
                TEST_ROOT_DIRECTORY.resolve("author-" + uniqueSuffix));
        remoteRepository.pushFile("src/App.java", "class App {}\n");
        remoteRepository.pushFile("package.json", "{}\n");
        // The owner's build-file list (its PUT checks the repository through the mirror, which this test does not run).
        com.securedev.backend.project.ProjectBuildFiles buildFiles =
                new com.securedev.backend.project.ProjectBuildFiles(companyId, sharedProjectId, ownerUserAccount.getUserAccountId());
        buildFiles.replaceFileNames(List.of("package.json"), ownerUserAccount.getUserAccountId(), java.time.Instant.now());
        projectBuildFilesRepository.save(buildFiles);
        mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"githubLogin\":\"" + memberUserAccount.getGithubLogin() + "\",\"sharedFolderPath\":\"src\"}"))
                .andExpect(status().isCreated());

        ownerWorkspaceId = "ws-co" + uniqueSuffix;
        ownerWorkTree = createReadyWorkspace(ownerWorkspaceId, ownerUserAccount, null);
        memberWorkspaceId = "ws-cm" + uniqueSuffix;
        memberWorkTree = createReadyWorkspace(memberWorkspaceId, memberUserAccount, "src");
        signInAs(memberUserAccount);
    }

    // ---------- create, then the normal flow ----------

    @Test
    void aMemberCreatesAFileWithItsParentsThenSavesWithIfMatchAndCommitsIt() throws Exception {
        MvcResult created = createFile(memberWorkspaceId, "src/components/Button.jsx", "export const Button = 1;\r\n")
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(jsonPath("$.path").value("src/components/Button.jsx"))
                .andExpect(jsonPath("$.sizeBytes").value(26))
                .andReturn();
        String eTag = created.getResponse().getHeader("ETag");
        assertEquals("\"" + JsonPath.read(created.getResponse().getContentAsString(), "$.version") + "\"", eTag);
        Path file = memberWorkTree.resolve("src/components/Button.jsx");
        assertEquals("export const Button = 1;\r\n", Files.readString(file), "written exactly as sent (CRLF kept)");
        assertEquals("rw-r--r--", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        assertEquals("rwxr-xr-x", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.getParent())));

        mockMvc.perform(get("/api/v1/workspaces/{id}/changes", memberWorkspaceId))
                .andExpect(jsonPath("$[0].path").value("src/components/Button.jsx"))
                .andExpect(jsonPath("$[0].changeType").value("UNTRACKED"));
        mockMvc.perform(put("/api/v1/workspaces/{id}/files/content", memberWorkspaceId).param("path", "src/components/Button.jsx")
                        .header("If-Match", eTag).contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"v2\\n\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/workspaces/{id}/files/content", memberWorkspaceId).param("path", "src/components/Button.jsx")
                        .header("If-Match", eTag).contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"v3\\n\"}"))
                .andExpect(status().isConflict()); // the ETag of v1 no longer matches

        mockMvc.perform(post("/api/v1/workspaces/{id}/branches", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"c2-new-file\"}")).andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/workspaces/{id}/commits", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"Add Button\",\"paths\":[\"src/components/Button.jsx\"]}")).andExpect(status().isCreated());
        mockMvc.perform(get("/api/v1/workspaces/{id}/changes", memberWorkspaceId)).andExpect(jsonPath("$").isEmpty());

        assertEquals(List.of("WORKSPACE_FOLDER_CREATED src/components", "WORKSPACE_FILE_CREATED src/components/Button.jsx"),
                audit("WORKSPACE_F%_CREATED"));
    }

    @Test
    void aViewerMayReadTheirWorkspaceButNeverChangeCode() throws Exception {
        jdbcTemplate.update("UPDATE user_accounts SET company_role = 'VIEWER' WHERE user_account_id = ?",
                memberUserAccount.getUserAccountId());
        String readOnly = "Your role can view this project but not change it";

        mockMvc.perform(get("/api/v1/workspaces/{id}/files", memberWorkspaceId)).andExpect(status().isOk());
        createFile(memberWorkspaceId, "src/viewer.js", "x").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(readOnly));
        mockMvc.perform(post("/api/v1/workspaces/{id}/files/folders", memberWorkspaceId).param("path", "src/viewer"))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/workspaces/{id}/files/content", memberWorkspaceId).param("path", "src/App.java")
                        .header("If-Match", "\"x\"").contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"v2\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/workspaces/{id}/branches", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"viewer-branch\"}")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/workspaces/{id}/commits", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"x\",\"paths\":[\"src/App.java\"]}")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/workspaces/{id}/changes/discard", memberWorkspaceId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"paths\":[\"src/App.java\"]}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/workspaces/{id}/terminal-sessions", memberWorkspaceId))
                .andExpect(status().isForbidden());
        assertFalse(Files.exists(memberWorkTree.resolve("src/viewer.js")));
    }

    @Test
    void foldersAreCreatedWithParentsAndAnEmptyFolderIsNoGitChange() throws Exception {
        createFolder(memberWorkspaceId, "src/features/payments").andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("DIRECTORY"))
                .andExpect(jsonPath("$.path").value("src/features/payments"))
                .andExpect(jsonPath("$.name").value("payments"))
                .andExpect(header().doesNotExist("ETag"));
        assertTrue(Files.isDirectory(memberWorkTree.resolve("src/features/payments"), LinkOption.NOFOLLOW_LINKS));
        mockMvc.perform(get("/api/v1/workspaces/{id}/changes", memberWorkspaceId)).andExpect(jsonPath("$").isEmpty());
        mockMvc.perform(get("/api/v1/workspaces/{id}/files", memberWorkspaceId).param("path", "src/features"))
                .andExpect(jsonPath("$[0].path").value("src/features/payments"));
        createFolder(memberWorkspaceId, "src/features").andExpect(status().isConflict());
        createFile(memberWorkspaceId, "src/features", "x").andExpect(status().isConflict());
        assertEquals(List.of("WORKSPACE_FOLDER_CREATED src/features", "WORKSPACE_FOLDER_CREATED src/features/payments"),
                audit("WORKSPACE_FOLDER_CREATED"));
    }

    // ---------- refusals: the same answers a save gives ----------

    @Test
    void invalidPathsAreRefusedAndNothingIsWritten() throws Exception {
        assertEquals(400, createFileRaw(memberWorkspaceId, "%2e%2e%2fx.txt"), "encoded ../");
        assertEquals(400, createFileRaw(memberWorkspaceId, "src%2f..%2f..%2fx.txt"), "encoded escape");
        for (String invalid : List.of("../x.txt", "src/../../x.txt", "/etc/passwd", "src/./a.js", "src/a\u0001.js",
                "src/" + "a".repeat(256), "src/" + "abcdefghi/".repeat(103) + "x")) {
            createFile(memberWorkspaceId, invalid, "x").andExpect(status().isBadRequest());
        }
        createFile(memberWorkspaceId, "src/" + "a".repeat(255), "x").andExpect(status().isCreated());
        createFile(memberWorkspaceId, "src/ok.js", "binary\u0000").andExpect(status().isBadRequest());
        createFile(memberWorkspaceId, "src/huge.txt", "x".repeat(FileContentRules.MAX_TEXT_BYTES + 1))
                .andExpect(status().isPayloadTooLarge());
        assertFalse(Files.exists(memberWorkTree.resolve("src/ok.js")));
        assertFalse(Files.exists(memberWorkTree.resolve("src/huge.txt")));
        assertFalse(Files.exists(memberWorkTree.resolve("x.txt")));
        assertFalse(Files.exists(TEST_ROOT_DIRECTORY.resolve("workspaces/x.txt")));
    }

    @Test
    void aMemberGetsSavesAnswersOutsideTheFolderForBuildFilesAndHiddenNames() throws Exception {
        createFile(memberWorkspaceId, "docs/readme.md", "x").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This path is not shared with you"));
        createFile(memberWorkspaceId, "notes.txt", "x").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This path is not shared with you"));
        createFolder(memberWorkspaceId, "docs").andExpect(status().isForbidden());
        createFile(memberWorkspaceId, ".securedev/services.yaml", "x").andExpect(status().isForbidden());
        createFile(memberWorkspaceId, "package.json", "{}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Build files are read-only for folder members"));
        for (String hidden : List.of("src/node_modules/x.js", "node_modules/x.js", ".git/hooks/pre-commit",
                "src/.GIT/config", "src/Node_Modules/y")) {
            createFile(memberWorkspaceId, hidden, "x").andExpect(status().isNotFound());
        }
        createFolder(memberWorkspaceId, "src/node_modules").andExpect(status().isNotFound());
        createFile(memberWorkspaceId, "src/App.java", "overwrite?").andExpect(status().isConflict());
        createFile(memberWorkspaceId, "src/App.java/inner.js", "x").andExpect(status().isConflict());
        assertEquals("class App {}\n", Files.readString(memberWorkTree.resolve("src/App.java")), "never overwritten");
        assertTrue(audit("ACCESS_DENIED").stream().anyMatch(target -> target.equals("ACCESS_DENIED read-only build file: package.json")));
        assertTrue(audit("ACCESS_DENIED").stream().anyMatch(target -> target.equals("ACCESS_DENIED path outside share: docs/readme.md")));

        signInAs(ownerUserAccount);
        createFile(memberWorkspaceId, "src/x.js", "x").andExpect(status().isNotFound()); // not the owner's workspace
    }

    @Test
    void theOwnerMayCreateAtTheRootAndInSecureDevsFolder() throws Exception {
        signInAs(ownerUserAccount);
        createFile(ownerWorkspaceId, "NOTES.md", "# notes\n").andExpect(status().isCreated());
        createFile(ownerWorkspaceId, ".securedev/services.yaml", "services: []\n").andExpect(status().isCreated());
        createFile(ownerWorkspaceId, "package.json", "{}").andExpect(status().isConflict()); // exists; never overwritten
        createFile(ownerWorkspaceId, "node_modules/x.js", "x").andExpect(status().isNotFound());
        assertTrue(Files.isRegularFile(ownerWorkTree.resolve(".securedev/services.yaml")));
    }

    @Test
    void neverThroughALinkAndALinkIsAnExistingPath() throws Exception {
        Path outside = Files.createDirectories(TEST_ROOT_DIRECTORY.resolve("outside-" + uniqueSuffix));
        Files.createSymbolicLink(memberWorkTree.resolve("src/out"), outside);
        Files.createDirectories(memberWorkTree.resolve("src/real"));
        Files.createSymbolicLink(memberWorkTree.resolve("src/inner"), memberWorkTree.resolve("src/real"));
        Files.createSymbolicLink(memberWorkTree.resolve("src/dangling.js"), outside.resolve("missing.js"));

        createFile(memberWorkspaceId, "src/out/x.js", "x").andExpect(status().isBadRequest());
        createFolder(memberWorkspaceId, "src/out/deeper/x").andExpect(status().isBadRequest());
        createFile(memberWorkspaceId, "src/inner/x.js", "x").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("This path goes through a link; edit it in the terminal"));
        createFile(memberWorkspaceId, "src/dangling.js", "x").andExpect(status().isConflict());
        // C2 (f): a save never goes through a link either, even one that stays inside the workspace.
        Files.writeString(memberWorkTree.resolve("src/real/y.js"), "y");
        mockMvc.perform(put("/api/v1/workspaces/{id}/files/content", memberWorkspaceId).param("path", "src/inner/y.js")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"changed\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("This path goes through a link; edit it in the terminal"));
        assertEquals("y", Files.readString(memberWorkTree.resolve("src/real/y.js")));

        try (var outsideEntries = Files.list(outside)) {
            assertEquals(0, outsideEntries.count(), "nothing was written through a link");
        }
        assertFalse(Files.exists(memberWorkTree.resolve("src/real/x.js")));
    }

    @Test
    void twoConcurrentCreatesOfTheSamePathGiveExactlyOne201() throws Exception {
        int attempts = 8;
        ExecutorService executorService = Executors.newFixedThreadPool(attempts);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int attempt = 0; attempt < attempts; attempt++) {
            String content = "attempt " + attempt + "\n";
            results.add(executorService.submit(() -> {
                start.await();
                return createFile(memberWorkspaceId, "src/race.txt", content).andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> result : results) {
            statuses.add(result.get(30, TimeUnit.SECONDS));
        }
        executorService.shutdown();
        assertEquals(1, Collections.frequency(statuses, 201), statuses.toString());
        assertEquals(attempts - 1, Collections.frequency(statuses, 409), statuses.toString());
        assertTrue(Files.readString(memberWorkTree.resolve("src/race.txt")).startsWith("attempt "));
        assertEquals(1, audit("WORKSPACE_FILE_CREATED").size());
    }

    @Test
    void dotSegmentsAreNowRefusedForReadsAndSavesToo() throws Exception {
        signInAs(ownerUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/files/content", ownerWorkspaceId).param("path", "src/./App.java"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/workspaces/{id}/files/content", ownerWorkspaceId).param("path", "src/App.java"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/workspaces/{id}/files/content", ownerWorkspaceId).param("path", "src/x/../App.java")
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"x\"}")).andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/v1/workspaces/{id}/files/content", ownerWorkspaceId).param("path", "src/App.java")
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"a\\u0000b\"}")).andExpect(status().isBadRequest());
    }

    // ---------- content size and write rate ----------

    @Test
    void largeTextFilesUpTo5MbCreateAndSaveAndBiggerOnesGetAClearMessage() throws Exception {
        String fourMegabytes = "{\"lockfileVersion\": 3}\n" + "x".repeat(4 * 1024 * 1024);
        createFile(memberWorkspaceId, "src/package-lock.json", fourMegabytes).andExpect(status().isCreated());
        mockMvc.perform(put("/api/v1/workspaces/{id}/files/content", memberWorkspaceId).param("path", "src/package-lock.json")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"" + "y".repeat(FileContentRules.MAX_TEXT_BYTES) + "\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/workspaces/{id}/files/content", memberWorkspaceId).param("path", "src/package-lock.json")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"" + "y".repeat(FileContentRules.MAX_TEXT_BYTES + 1) + "\"}"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.message").value(
                        "The file is larger than 5 MB, the most a save or create accepts. Edit large files in the terminal."));
    }

    @Test
    void writesAreLimitedPerUserWithRetryAfter() throws Exception {
        int created = 0;
        MvcResult limited = null;
        for (int write = 0; write < 400 && limited == null; write++) {
            MvcResult result = createFile(memberWorkspaceId, "src/burst/f" + write + ".txt", "x").andReturn();
            if (result.getResponse().getStatus() == 429) {
                limited = result;
            } else {
                assertEquals(201, result.getResponse().getStatus());
                created++;
            }
        }
        assertTrue(limited != null, "the burst ran out");
        assertTrue(created >= 100, "the burst of 100 is allowed: " + created);
        assertTrue(Integer.parseInt(limited.getResponse().getHeader("Retry-After")) >= 1);
        assertEquals("{\"status\":429,\"error\":\"Too Many Requests\",\"message\":\"Too many file changes at once. Please wait a moment.\","
                + "\"path\":\"/api/v1/workspaces/" + memberWorkspaceId + "/files/content\"}", limited.getResponse().getContentAsString());
        // Another user has their own budget.
        signInAs(ownerUserAccount);
        createFile(ownerWorkspaceId, "src/owner.txt", "x").andExpect(status().isCreated());
    }

    // ---------- helpers ----------

    private ResultActions createFile(String workspaceId, String path, String content) throws Exception {
        return mockMvc.perform(post("/api/v1/workspaces/{id}/files/content", workspaceId).param("path", path)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":" + tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(content) + "}"));
    }

    /** The query exactly as a client sends it (percent-encoded), decoded once by the server like any request. */
    private int createFileRaw(String workspaceId, String encodedPath) throws Exception {
        return mockMvc.perform(post(URI.create("/api/v1/workspaces/" + workspaceId + "/files/content?path=" + encodedPath))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"x\"}"))
                .andReturn().getResponse().getStatus();
    }

    private ResultActions createFolder(String workspaceId, String path) throws Exception {
        return mockMvc.perform(post("/api/v1/workspaces/{id}/files/folders", workspaceId).param("path", path));
    }

    private List<String> audit(String auditEventTypePattern) {
        return jdbcTemplate.queryForList("SELECT CONCAT(audit_event_type, ' ', audit_target_description) FROM audit_events "
                + "WHERE shared_project_id = ? AND audit_event_type LIKE ? ORDER BY audit_event_id", String.class,
                sharedProjectId, auditEventTypePattern);
    }

    private Path createReadyWorkspace(String workspaceId, UserAccount workspaceUserAccount, String sharedFolderPath) {
        Path workspaceDirectoryPath = workspaceStorageLocator.workTreePathOf(workspaceId);
        workspaceGitService.cloneWorkspaceFromMirror(remoteRepository.bareRepositoryPath(), "main",
                githubRepoFullName(), workspaceGitLocation(workspaceId),
                sharedFolderPath);
        Workspace workspace = new Workspace(workspaceId, sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(),
                workspaceUserAccount, workspaceDirectoryPath.toString());
        workspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(workspace);
        return workspaceDirectoryPath;
    }

    private String githubRepoFullName() {
        return sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow().getGithubRepoFullName();
    }

    private WorkspaceGitLocation workspaceGitLocation(String workspaceId) {
        return workspaceStorageLocator.gitLocationOf(workspaceId, workspaceStorageLocator.workTreePathOf(workspaceId));
    }

    private UserAccount registerUser(String githubLogin) {
        return testTenants.user(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(), githubLogin, null);
    }

    private UserAccount registerOwner(String githubLogin) {
        return testTenants.owner(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(), githubLogin, null);
    }

    private void signInAs(UserAccount userAccount) {
        when(currentUserProvider.getCurrentUserAccountId()).thenReturn(userAccount.getUserAccountId());
    }
}
