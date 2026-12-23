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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature C2 Part 3 end to end with real git (a local bare repo stands in for GitHub): rename and delete with a
 * create's rules for every path; never the workspace folder, a member's shared folder itself or a root build file;
 * a rename never replaces; a non-empty folder only with recursive; never through a link; audited without content;
 * the changes view shows the result; the per-user write limit counts them.
 */
@SpringBootTest
@AutoConfigureMockMvc
class WorkspaceFileRenameDeleteApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(986_000L);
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
            return Files.createTempDirectory("securedev-rename-delete-test").toRealPath();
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
        ownerUserAccount = registerOwner("c3-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("c3-member-" + uniqueSuffix);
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

        ownerWorkspaceId = "ws-ro" + uniqueSuffix;
        ownerWorkTree = createReadyWorkspace(ownerWorkspaceId, ownerUserAccount, null);
        memberWorkspaceId = "ws-rm" + uniqueSuffix;
        memberWorkTree = createReadyWorkspace(memberWorkspaceId, memberUserAccount, "src");
        signInAs(memberUserAccount);
    }

    // ---------- rename ----------

    @Test
    void aMemberRenamesAFileAndAFolderInTheirShareAndTheChangesViewShowsIt() throws Exception {
        rename(memberWorkspaceId, "src/App.java", "src/Main.java").andExpect(status().isOk())
                .andExpect(jsonPath("$.path").value("src/Main.java")).andExpect(jsonPath("$.type").value("FILE"));
        assertEquals("class App {}\n", Files.readString(memberWorkTree.resolve("src/Main.java")));
        assertFalse(Files.exists(memberWorkTree.resolve("src/App.java")));
        // A rename shows as the old file deleted and a new one (fine).
        String changes = mockMvc.perform(get("/api/v1/workspaces/{id}/changes", memberWorkspaceId))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(changes.contains("\"path\":\"src/App.java\",\"previousPath\":null,\"changeType\":\"DELETED\"")
                || changes.contains("\"changeType\":\"RENAMED\""), changes);
        assertTrue(changes.contains("src/Main.java"), changes);

        createFolder(memberWorkspaceId, "src/lib/deep").andExpect(status().isCreated());
        createFile(memberWorkspaceId, "src/lib/deep/x.js", "x").andExpect(status().isCreated());
        rename(memberWorkspaceId, "src/lib", "src/library").andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("DIRECTORY"));
        assertEquals("x", Files.readString(memberWorkTree.resolve("src/library/deep/x.js")));
        assertEquals(List.of("WORKSPACE_FILE_RENAMED src/App.java -> src/Main.java",
                "WORKSPACE_FILE_RENAMED src/lib -> src/library"), audit("WORKSPACE_FILE_RENAMED"));
    }

    @Test
    void aRenameNeverReplacesAndItsTargetFolderMustExist() throws Exception {
        createFile(memberWorkspaceId, "src/other.java", "other").andExpect(status().isCreated());
        rename(memberWorkspaceId, "src/App.java", "src/other.java").andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("A file or folder with this name already exists"));
        assertEquals("other", Files.readString(memberWorkTree.resolve("src/other.java")));
        assertEquals("class App {}\n", Files.readString(memberWorkTree.resolve("src/App.java")));
        rename(memberWorkspaceId, "src/App.java", "src/missing/App.java").andExpect(status().isNotFound());
        rename(memberWorkspaceId, "src/nothing.java", "src/x.java").andExpect(status().isNotFound());
        createFolder(memberWorkspaceId, "src/box").andExpect(status().isCreated());
        rename(memberWorkspaceId, "src/box", "src/box/inner").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A folder can't be moved into itself"));
        assertTrue(audit("WORKSPACE_FILE_RENAMED").isEmpty());
    }

    @Test
    void neverTheWorkspaceFolderTheSharedFolderItselfBuildFilesOrOutsideTheShare() throws Exception {
        rename(memberWorkspaceId, "src", "source").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Your shared folder itself can't be renamed or deleted"));
        deletePath(memberWorkspaceId, "src", true).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Your shared folder itself can't be renamed or deleted"));
        rename(memberWorkspaceId, "package.json", "src/package.json").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Build files are read-only for folder members"));
        deletePath(memberWorkspaceId, "package.json", false).andExpect(status().isForbidden());
        rename(memberWorkspaceId, "src/App.java", "App.java").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This path is not shared with you"));
        rename(memberWorkspaceId, "src/App.java", "package.json").andExpect(status().isForbidden());
        for (String hidden : List.of("src/node_modules", ".git", "src/.GIT")) {
            rename(memberWorkspaceId, "src/App.java", hidden).andExpect(status().isNotFound());
            deletePath(memberWorkspaceId, hidden, true).andExpect(status().isNotFound());
        }
        rename(memberWorkspaceId, "src/../package.json", "src/p.json").andExpect(status().isBadRequest());
        assertTrue(audit("ACCESS_DENIED").contains("ACCESS_DENIED shared folder root: src"));

        signInAs(ownerUserAccount);
        deletePath(ownerWorkspaceId, "", true).andExpect(status().isBadRequest());
        rename(ownerWorkspaceId, "", "x").andExpect(status().isBadRequest());
        // Whole-project members may move root files, build files included.
        rename(ownerWorkspaceId, "package.json", "package.old.json").andExpect(status().isOk());
        assertEquals("{}\n", Files.readString(ownerWorkTree.resolve("package.old.json")));
        assertTrue(Files.exists(memberWorkTree.resolve("src/App.java")));
        assertTrue(Files.exists(memberWorkTree.resolve("src")), "the share root is still there");
    }

    // ---------- delete ----------

    @Test
    void deleteAFileAnEmptyFolderAndANonEmptyFolderOnlyWithRecursive() throws Exception {
        deletePath(memberWorkspaceId, "src/App.java", false).andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("FILE")).andExpect(jsonPath("$.removedEntries").value(1));
        assertFalse(Files.exists(memberWorkTree.resolve("src/App.java")));
        mockMvc.perform(get("/api/v1/workspaces/{id}/changes", memberWorkspaceId))
                .andExpect(jsonPath("$[0].path").value("src/App.java"))
                .andExpect(jsonPath("$[0].changeType").value("DELETED"));

        createFolder(memberWorkspaceId, "src/empty").andExpect(status().isCreated());
        deletePath(memberWorkspaceId, "src/empty", false).andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("DIRECTORY")).andExpect(jsonPath("$.removedEntries").value(1));

        createFile(memberWorkspaceId, "src/old/a.js", "a").andExpect(status().isCreated());
        createFile(memberWorkspaceId, "src/old/deeper/b.js", "b").andExpect(status().isCreated());
        deletePath(memberWorkspaceId, "src/old", false).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("This folder is not empty; delete it with everything in it"));
        assertTrue(Files.exists(memberWorkTree.resolve("src/old/deeper/b.js")));
        deletePath(memberWorkspaceId, "src/old", true).andExpect(status().isOk())
                .andExpect(jsonPath("$.removedEntries").value(4));
        assertFalse(Files.exists(memberWorkTree.resolve("src/old")));
        deletePath(memberWorkspaceId, "src/old", true).andExpect(status().isNotFound());

        assertEquals(List.of("WORKSPACE_FILE_DELETED src/App.java, file, 1 entries",
                "WORKSPACE_FILE_DELETED src/empty, folder, 1 entries",
                "WORKSPACE_FILE_DELETED src/old, recursive, 4 entries"), audit("WORKSPACE_FILE_DELETED"));
    }

    @Test
    void neverThroughALinkAndALinkInsideAFolderIsRemovedNotFollowed() throws Exception {
        Path outside = Files.createDirectories(TEST_ROOT_DIRECTORY.resolve("outside-" + uniqueSuffix));
        Files.writeString(outside.resolve("keep.txt"), "keep");
        Files.createSymbolicLink(memberWorkTree.resolve("src/out"), outside);
        Files.createDirectories(memberWorkTree.resolve("src/real"));
        Files.writeString(memberWorkTree.resolve("src/real/y.js"), "y");
        Files.createSymbolicLink(memberWorkTree.resolve("src/inner"), memberWorkTree.resolve("src/real"));

        rename(memberWorkspaceId, "src/out/keep.txt", "src/k.txt").andExpect(status().isBadRequest());
        rename(memberWorkspaceId, "src/App.java", "src/inner/App.java").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("This path goes through a link; edit it in the terminal"));
        rename(memberWorkspaceId, "src/out", "src/out2").andExpect(status().isBadRequest());
        deletePath(memberWorkspaceId, "src/out", true).andExpect(status().isBadRequest());
        deletePath(memberWorkspaceId, "src/inner/y.js", false).andExpect(status().isBadRequest());
        deletePath(memberWorkspaceId, "src/out/keep.txt", false).andExpect(status().isBadRequest());

        // A recursive delete removes a link it finds inside, never what it points to.
        Files.createDirectories(memberWorkTree.resolve("src/tree"));
        Files.createSymbolicLink(memberWorkTree.resolve("src/tree/escape"), outside);
        deletePath(memberWorkspaceId, "src/tree", true).andExpect(status().isOk())
                .andExpect(jsonPath("$.removedEntries").value(2));
        assertEquals("keep", Files.readString(outside.resolve("keep.txt")));
        assertEquals("y", Files.readString(memberWorkTree.resolve("src/real/y.js")));
        assertTrue(Files.isSymbolicLink(memberWorkTree.resolve("src/out")));
    }

    @Test
    void aViewerAndOtherPeoplesWorkspacesAreRefused() throws Exception {
        jdbcTemplate.update("UPDATE user_accounts SET company_role = 'VIEWER' WHERE user_account_id = ?",
                memberUserAccount.getUserAccountId());
        rename(memberWorkspaceId, "src/App.java", "src/B.java").andExpect(status().isForbidden());
        deletePath(memberWorkspaceId, "src/App.java", false).andExpect(status().isForbidden());
        assertTrue(Files.exists(memberWorkTree.resolve("src/App.java")));

        signInAs(ownerUserAccount);
        rename(memberWorkspaceId, "src/App.java", "src/B.java").andExpect(status().isNotFound());
        deletePath(memberWorkspaceId, "src/App.java", false).andExpect(status().isNotFound());
        assertTrue(Files.exists(memberWorkTree.resolve("src/App.java")));
    }

    @Test
    void renamesAndDeletesCountTowardsTheWriteLimit() throws Exception {
        MvcResult limited = null;
        for (int write = 0; write < 400 && limited == null; write++) {
            MvcResult result = (write % 2 == 0 ? rename(memberWorkspaceId, "src/App.java", "src/Other.java")
                    : rename(memberWorkspaceId, "src/Other.java", "src/App.java")).andReturn();
            if (result.getResponse().getStatus() == 429) {
                limited = result;
            } else {
                assertEquals(200, result.getResponse().getStatus());
            }
        }
        assertTrue(limited != null, "the burst ran out");
        assertTrue(Integer.parseInt(limited.getResponse().getHeader("Retry-After")) >= 1);
        // Deletes count too (each is a write, even one of a path that is not there): they run out of the same budget.
        boolean deleteLimited = false;
        for (int write = 0; write < 400 && !deleteLimited; write++) {
            deleteLimited = deletePath(memberWorkspaceId, "src/whatever.js", false).andReturn().getResponse().getStatus() == 429;
        }
        assertTrue(deleteLimited, "deletes are limited as well");
    }

    // ---------- helpers ----------

    private ResultActions rename(String workspaceId, String from, String to) throws Exception {
        return mockMvc.perform(post("/api/v1/workspaces/{id}/files/rename", workspaceId).param("from", from).param("to", to));
    }

    private ResultActions deletePath(String workspaceId, String path, boolean recursive) throws Exception {
        return mockMvc.perform(delete("/api/v1/workspaces/{id}/files", workspaceId).param("path", path)
                .param("recursive", String.valueOf(recursive)));
    }

    private ResultActions createFile(String workspaceId, String path, String content) throws Exception {
        return mockMvc.perform(post("/api/v1/workspaces/{id}/files/content", workspaceId).param("path", path)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":" + tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(content) + "}"));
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
