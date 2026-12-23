package com.securedev.backend.editor;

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
 * Workspace polish: the member's editor settings (autosave on by default) and their view state per workspace —
 * stored on the server as paths and positions only, checked like file reads, and filtered to what they may see now.
 * W-B1: a save through the API shows in the workspace changes.
 */
@SpringBootTest
@AutoConfigureMockMvc
class EditorStateApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(987_000L);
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
            return Files.createTempDirectory("securedev-editor-state-test").toRealPath();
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
        ownerUserAccount = registerOwner("ed-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("ed-member-" + uniqueSuffix);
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

        ownerWorkspaceId = "ws-eo" + uniqueSuffix;
        ownerWorkTree = createReadyWorkspace(ownerWorkspaceId, ownerUserAccount, null);
        memberWorkspaceId = "ws-em" + uniqueSuffix;
        memberWorkTree = createReadyWorkspace(memberWorkspaceId, memberUserAccount, "src");
        signInAs(memberUserAccount);
    }

    // ---------- editor settings ----------

    @Test
    void autosaveIsOnByDefaultAndEachMembersOwnSetting() throws Exception {
        mockMvc.perform(get("/api/v1/me/editor-settings")).andExpect(status().isOk()).andExpect(jsonPath("$.autosave").value(true));
        mockMvc.perform(put("/api/v1/me/editor-settings").contentType(MediaType.APPLICATION_JSON).content("{\"autosave\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.autosave").value(false));
        mockMvc.perform(get("/api/v1/me/editor-settings")).andExpect(jsonPath("$.autosave").value(false));
        mockMvc.perform(put("/api/v1/me/editor-settings").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        signInAs(ownerUserAccount);
        mockMvc.perform(get("/api/v1/me/editor-settings")).andExpect(jsonPath("$.autosave").value(true));
    }

    // ---------- view state ----------

    @Test
    void theViewStateIsKeptPerMemberAndWorkspaceAsPathsAndPositionsOnly() throws Exception {
        String state = "{\"tabs\":[{\"path\":\"src/App.java\",\"line\":12,\"column\":4,\"scrollTop\":240,"
                + "\"content\":\"class Secret {}\"}],\"activePath\":\"src/App.java\","
                + "\"panel\":{\"sidebar\":\"changes\",\"bottomTab\":\"setup\",\"bottomHidden\":true}}";
        mockMvc.perform(get("/api/v1/workspaces/{id}/view-state", memberWorkspaceId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.tabs").isEmpty());
        mockMvc.perform(put("/api/v1/workspaces/{id}/view-state", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON).content(state))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/workspaces/{id}/view-state", memberWorkspaceId))
                .andExpect(jsonPath("$.tabs[0].path").value("src/App.java"))
                .andExpect(jsonPath("$.tabs[0].line").value(12))
                .andExpect(jsonPath("$.tabs[0].scrollTop").value(240))
                .andExpect(jsonPath("$.activePath").value("src/App.java"))
                .andExpect(jsonPath("$.panel.bottomTab").value("setup"))
                .andExpect(jsonPath("$.panel.bottomHidden").value(true));
        String stored = jdbcTemplate.queryForObject("SELECT view_state_json FROM workspace_view_states WHERE workspace_id = ?",
                String.class, memberWorkspaceId);
        assertFalse(stored.contains("Secret"), "never content");

        // Someone else's workspace is not found; the owner's own workspace has its own (empty) state.
        signInAs(ownerUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/view-state", memberWorkspaceId)).andExpect(status().isNotFound());
        mockMvc.perform(put("/api/v1/workspaces/{id}/view-state", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON).content(state))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/workspaces/{id}/view-state", ownerWorkspaceId)).andExpect(jsonPath("$.tabs").isEmpty());
    }

    @Test
    void onlyPathsTheMemberMaySeeAndSanePositionsAreAccepted() throws Exception {
        for (String[] refused : new String[][]{
                {"docs/readme.md", "403"}, {".git/config", "404"}, {"src/node_modules/x.js", "404"}, {"../etc/passwd", "400"}}) {
            mockMvc.perform(put("/api/v1/workspaces/{id}/view-state", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON)
                            .content(viewState(refused[0], 1, 1, 0, null, null)))
                    .andExpect(status().is(Integer.parseInt(refused[1])));
        }
        mockMvc.perform(put("/api/v1/workspaces/{id}/view-state", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON)
                .content(viewState("src/App.java", 0, 1, 0, null, null))).andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/v1/workspaces/{id}/view-state", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON)
                .content(viewState("src/App.java", 1, 1, -5, null, null))).andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/v1/workspaces/{id}/view-state", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON)
                .content(viewState("src/App.java", 1, 1, 0, "src/Other.java", null))).andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/v1/workspaces/{id}/view-state", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON)
                .content(viewState("src/App.java", 1, 1, 0, null, "{\"sidebar\":\"<script>\"}"))).andExpect(status().isBadRequest());
        StringBuilder many = new StringBuilder("{\"tabs\":[");
        for (int tab = 0; tab < 31; tab++) {
            many.append(tab == 0 ? "" : ",").append("{\"path\":\"src/f").append(tab).append(".js\",\"line\":1,\"column\":1,\"scrollTop\":0}");
        }
        mockMvc.perform(put("/api/v1/workspaces/{id}/view-state", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON)
                .content(many.append("]}").toString())).andExpect(status().isBadRequest());
        // The build file a folder member may read can stay open.
        mockMvc.perform(put("/api/v1/workspaces/{id}/view-state", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON)
                .content(viewState("package.json", 1, 1, 0, "package.json", null))).andExpect(status().isOk());
    }

    @Test
    void pathsTheMemberMayNoLongerSeeAreLeftOutQuietly() throws Exception {
        mockMvc.perform(put("/api/v1/workspaces/{id}/view-state", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON)
                .content(viewState("src/App.java", 3, 1, 0, "src/App.java", null))).andExpect(status().isOk());
        // Stored earlier, before the scope changed (written directly: the API would refuse it now).
        jdbcTemplate.update("UPDATE workspace_view_states SET view_state_json = ? WHERE workspace_id = ?",
                "{\"tabs\":[{\"path\":\"docs/old.md\",\"line\":1,\"column\":1,\"scrollTop\":0},"
                        + "{\"path\":\"src/App.java\",\"line\":3,\"column\":1,\"scrollTop\":0},"
                        + "{\"path\":\".git/config\",\"line\":1,\"column\":1,\"scrollTop\":0}],\"activePath\":\"docs/old.md\"}",
                memberWorkspaceId);
        mockMvc.perform(get("/api/v1/workspaces/{id}/view-state", memberWorkspaceId))
                .andExpect(jsonPath("$.tabs.length()").value(1))
                .andExpect(jsonPath("$.tabs[0].path").value("src/App.java"))
                .andExpect(jsonPath("$.activePath").doesNotExist());
        assertTrue(audit("ACCESS_DENIED").isEmpty(), "reading back is quiet");
    }

    // ---------- W-B1 ----------

    @Test
    void aSaveThroughTheApiShowsInTheWorkspaceChanges() throws Exception {
        mockMvc.perform(put("/api/v1/workspaces/{id}/files/content", memberWorkspaceId).param("path", "src/App.java")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"class App { int x; }\\n\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/workspaces/{id}/changes", memberWorkspaceId))
                .andExpect(jsonPath("$[0].path").value("src/App.java"))
                .andExpect(jsonPath("$[0].changeType").value("MODIFIED"));
    }

    private static String viewState(String path, int line, int column, int scrollTop, String activePath, String panel) {
        return "{\"tabs\":[{\"path\":\"" + path + "\",\"line\":" + line + ",\"column\":" + column + ",\"scrollTop\":" + scrollTop + "}]"
                + (activePath == null ? "" : ",\"activePath\":\"" + activePath + "\"")
                + (panel == null ? "" : ",\"panel\":" + panel) + "}";
    }

    // ---------- helpers ----------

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
