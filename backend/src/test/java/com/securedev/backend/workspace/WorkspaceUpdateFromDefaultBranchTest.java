package com.securedev.backend.workspace;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.git.GitCommitAuthor;
import com.securedev.backend.git.LocalGitTestRepository;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.git.WorkspaceGitLocation;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
 * Feature K (K7, K9, K12) with real git: a folder member updates from the default branch (fast-forward, merge,
 * up to date), is refused while dirty (with a distinct message for build files only), gets an aborted update
 * with in-folder paths only on conflicts, discards changes, and saves files with If-Match. A local bare repo
 * stands in for the project's mirror. NOT @Transactional (real per-request transactions).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(WorkspaceUpdateFromDefaultBranchTest.LocalRemoteGitConfiguration.class)
class WorkspaceUpdateFromDefaultBranchTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(999_600L);
    private static final Path TEST_ROOT_DIRECTORY = createTestRootDirectory();
    private static final String APP_V1 = "class App {\n    int value = 1;\n}\n";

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

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private SharedProjectRepository sharedProjectRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceStorageLocator workspaceStorageLocator;

    @Autowired
    private WorkspaceGitService workspaceGitService;

    @Autowired
    private WorkspaceGitLocks workspaceGitLocks;

    @Autowired
    private AuditService auditService;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    @MockitoBean
    private RepositoryMirrorService repositoryMirrorService;

    private LocalGitTestRepository mirrorStandIn;
    @Autowired
    private com.securedev.backend.user.UserAccountRepository userAccountRepository;
    private UserAccount memberUserAccount;
    private Long sharedProjectId;
    private String memberWorkspaceId;
    private Path memberWorkTree;
    private WorkspaceGitLocation memberGitLocation;

    private static Path createTestRootDirectory() {
        try {
            return Files.createTempDirectory("securedev-workspace-update-test").toRealPath();
        } catch (IOException ioException) {
            throw new IllegalStateException(ioException);
        }
    }

    @AfterAll
    static void deleteTestRootDirectory() throws IOException {
        FileSystemUtils.deleteRecursively(TEST_ROOT_DIRECTORY);
    }

    @BeforeEach
    void folderMemberWithAWorkspace() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        UserAccount ownerUserAccount = registerOwner("ku-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("ku-member-" + uniqueSuffix);
        signInAs(ownerUserAccount);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString())).thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        when(repositoryMirrorService.hasRegularRootFileAtBranch(any(), anyString(), anyString())).thenReturn(true);

        String githubRepoName = "ku-repo-" + uniqueSuffix;
        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"ku-org\",\"githubRepoName\":\"" + githubRepoName + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubLogin\":\"" + memberUserAccount.getGithubLogin() + "\",\"sharedFolderPath\":\"src\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(put("/api/v1/projects/{id}/build-files", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileNames\":[\"package.json\",\"tsconfig.json\"]}"))
                .andExpect(status().isOk());

        mirrorStandIn = new LocalGitTestRepository(TEST_ROOT_DIRECTORY.resolve("remote"),
                "ku-org/" + githubRepoName, TEST_ROOT_DIRECTORY.resolve("author-" + uniqueSuffix));
        mirrorStandIn.pushFile("src/App.java", APP_V1);
        mirrorStandIn.pushFile("package.json", "{}\n");
        mirrorStandIn.pushFile("docs/guide.md", "guide\n");
        when(repositoryMirrorService.findRepositoryMirrorPath(sharedProjectId))
                .thenReturn(Optional.of(mirrorStandIn.bareRepositoryPath()));

        memberWorkspaceId = "ws-ku" + uniqueSuffix;
        memberWorkTree = workspaceStorageLocator.workTreePathOf(memberWorkspaceId);
        memberGitLocation = workspaceStorageLocator.gitLocationOf(memberWorkspaceId, memberWorkTree);
        // tsconfig.json is a build file that does not exist on main yet (the I3-O1 case).
        workspaceGitService.cloneWorkspaceFromMirror(mirrorStandIn.bareRepositoryPath(), "main", "ku-org/" + githubRepoName,
                memberGitLocation, "src", List.of("package.json", "tsconfig.json"));
        Workspace memberWorkspace = new Workspace(memberWorkspaceId,
                sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(), memberUserAccount, memberWorkTree.toString());
        memberWorkspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(memberWorkspace);
        signInAs(memberUserAccount);
    }

    // ---------- K7: update ----------

    /** BS-B2: an update may create a merge commit, so it needs a linked GitHub identity too; nothing changes. */
    @Test
    void anAccountWithoutALinkedGithubIdentityLinksItFirst() throws Exception {
        String newMainCommit = mirrorStandIn.pushFile("src/New.java", "class New {}\n");
        memberUserAccount.unlinkGithubIdentity();
        userAccountRepository.save(memberUserAccount);
        update().andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.startsWith("Link your GitHub account first")));
        assertFalse(Files.exists(memberWorkTree.resolve("src/New.java")), newMainCommit + " not merged");
    }

    @Test
    void noOwnCommitsFastForwardsBringsInANewBuildFileAndIsThenUpToDate() throws Exception {
        String newMainCommit = mirrorStandIn.pushFile("src/New.java", "class New {}\n");
        mirrorStandIn.pushFile("tsconfig.json", "{\"strict\":true}\n");
        mirrorStandIn.pushFile("docs/secret-plan.md", "not shared\n");
        String finalMainCommit = mirrorStandIn.pushFile("src/Later.java", "class Later {}\n");
        mockMvc.perform(get("/api/v1/workspaces/{id}/sync-status", memberWorkspaceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commitsBehind").value(4))
                .andExpect(jsonPath("$.changedFilesInYourFolder").value(2));

        update().andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("FAST_FORWARDED"))
                .andExpect(jsonPath("$.newHeadSha").value(finalMainCommit));

        assertNotEquals(newMainCommit, finalMainCommit);
        assertTrue(Files.exists(memberWorkTree.resolve("src/New.java")));
        assertEquals("{\"strict\":true}\n", Files.readString(memberWorkTree.resolve("tsconfig.json")),
                "a listed build file that arrives with the update appears");
        assertFalse(Files.exists(memberWorkTree.resolve("docs")), "never outside the folder + build files");
        mockMvc.perform(get("/api/v1/workspaces/{id}/sync-status", memberWorkspaceId))
                .andExpect(jsonPath("$.commitsBehind").value(0));
        update().andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("UP_TO_DATE"));
        assertEquals(List.of(memberWorkspaceId + ": FAST_FORWARDED " + finalMainCommit.substring(0, 7)),
                auditTargetsOf("WORKSPACE_UPDATED_FROM_DEFAULT_BRANCH"), "UP_TO_DATE is not audited");
    }

    @Test
    void ownCommitsGetAMergeCommitAndTheSparseFolderSurvives() throws Exception {
        createOwnBranchAndCommit("src/Mine.java", "class Mine {}\n");
        mirrorStandIn.pushFile("src/Theirs.java", "class Theirs {}\n");
        mirrorStandIn.pushFile("docs/secret-plan.md", "not shared\n");
        String sparsePatternsBefore = git("sparse-checkout", "list");

        String updateJson = update().andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("MERGED"))
                .andReturn().getResponse().getContentAsString();

        String newHeadSha = JsonPath.read(updateJson, "$.newHeadSha");
        assertEquals(git("rev-parse", "HEAD"), newHeadSha);
        assertEquals(2, git("rev-list", "--parents", "-n", "1", "HEAD").split(" ").length - 1);
        assertEquals(memberUserAccount.getGithubLogin(), git("log", "-1", "--format=%an"));
        assertEquals("SecureDev", git("log", "-1", "--format=%cn"));
        assertTrue(Files.exists(memberWorkTree.resolve("src/Theirs.java")));
        assertTrue(Files.exists(memberWorkTree.resolve("src/Mine.java")));
        assertTrue(Files.exists(memberWorkTree.resolve("package.json")), "build file kept");
        assertFalse(Files.exists(memberWorkTree.resolve("docs")));
        assertEquals(sparsePatternsBefore, git("sparse-checkout", "list"));
        assertEquals("", git("status", "--porcelain"));
        assertEquals(List.of(memberWorkspaceId + ": MERGED " + newHeadSha.substring(0, 7)),
                auditTargetsOf("WORKSPACE_UPDATED_FROM_DEFAULT_BRANCH"));
    }

    @Test
    void uncommittedChangesAreRefusedAndNothingChanges() throws Exception {
        mirrorStandIn.pushFile("src/New.java", "class New {}\n");
        String headBefore = git("rev-parse", "HEAD");
        Files.writeString(memberWorkTree.resolve("src/App.java"), "edited\n");
        Files.writeString(memberWorkTree.resolve("package.json"), "{\"edited\":true}\n");

        update().andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("Commit your changes first"));

        assertEquals(headBefore, git("rev-parse", "HEAD"));
        assertEquals("edited\n", Files.readString(memberWorkTree.resolve("src/App.java")), "never discarded");
        assertFalse(Files.exists(memberWorkTree.resolve("src/New.java")));
    }

    @Test
    void onlyChangedBuildFilesGetADistinctMessageAndDiscardingThemUnblocksTheUpdate() throws Exception {
        mirrorStandIn.pushFile("src/New.java", "class New {}\n");
        Files.writeString(memberWorkTree.resolve("package.json"), "{\"edited\":true}\n");

        update().andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Build files were changed — discard them to update"));
        assertEquals("{\"edited\":true}\n", Files.readString(memberWorkTree.resolve("package.json")),
                "no automatic discard during an update");

        discard("{\"paths\":[\"package.json\"]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.discardedFileCount").value(1))
                .andExpect(jsonPath("$.remainingChangeCount").value(0));
        assertEquals("{}\n", Files.readString(memberWorkTree.resolve("package.json")));
        update().andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("FAST_FORWARDED"));
    }

    @Test
    void conflictIsAbortedTheWorkspaceIsUnchangedAndOnlyInFolderPathsAreListed() throws Exception {
        createOwnBranchAndCommit("src/App.java", "class App {\n    int value = 2;\n}\n");
        // An older commit of this branch also changed a file outside today's folder (e.g. before the scope shrank).
        git("sparse-checkout", "disable");
        Files.writeString(memberWorkTree.resolve("docs/guide.md"), "member guide\n");
        workspaceGitService.commit(memberGitLocation, "outside", List.of("docs/guide.md"),
                GitCommitAuthor.ofGithubUser(memberUserAccount.getGithubLogin(), memberUserAccount.getGithubUserId()));
        workspaceGitService.applySparseCheckout(memberGitLocation, "src", List.of("package.json", "tsconfig.json"));
        mirrorStandIn.pushFile("src/App.java", "class App {\n    int value = 3;\n}\n");
        mirrorStandIn.pushFile("docs/guide.md", "main guide\n");
        mirrorStandIn.pushFile("src/Clean.java", "class Clean {}\n");
        String headBefore = git("rev-parse", "HEAD");
        assertFalse(Files.exists(memberWorkTree.resolve("docs")));

        String conflictJson = update().andExpect(status().isConflict())
                .andExpect(jsonPath("$.conflictingPaths.length()").value(1))
                .andExpect(jsonPath("$.conflictingPaths[0]").value("src/App.java"))
                .andReturn().getResponse().getContentAsString();

        assertFalse(conflictJson.contains("docs"), "nothing outside the member's folder");
        assertFalse(conflictJson.contains("value"), "no file content");
        assertEquals(headBefore, git("rev-parse", "HEAD"));
        assertEquals("", git("status", "--porcelain"));
        assertEquals("class App {\n    int value = 2;\n}\n", Files.readString(memberWorkTree.resolve("src/App.java")));
        assertFalse(Files.exists(memberWorkTree.resolve("src/Clean.java")), "non-conflicting changes rolled back too");
        assertFalse(Files.exists(memberWorkTree.resolve("docs")),
                "a conflicting file outside the folder is not left on disk by the abort");
        mockMvc.perform(get("/api/v1/workspaces/{id}/changes", memberWorkspaceId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        assertEquals(List.of(memberWorkspaceId + ": 2 files"), auditTargetsOf("WORKSPACE_UPDATE_CONFLICT"),
                "count only");
    }

    @Test
    void anUpdateWaitsForTheSameLockAsCommitAndPush() throws Exception {
        mirrorStandIn.pushFile("src/New.java", "class New {}\n");
        CountDownLatch lockHeld = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            Future<?> lockHolder = threads.submit(() -> workspaceGitLocks.withWorkspaceGitLock(memberWorkspaceId, () -> {
                lockHeld.countDown();
                awaitQuietly(releaseLock);
                return null;
            }));
            assertTrue(lockHeld.await(5, TimeUnit.SECONDS));
            Future<MvcResult> pendingUpdate = threads.submit(() -> update().andReturn());

            assertThrows(TimeoutException.class, () -> pendingUpdate.get(500, TimeUnit.MILLISECONDS),
                    "the update waits while another git task (e.g. a commit) holds the workspace lock");
            assertFalse(Files.exists(memberWorkTree.resolve("src/New.java")));

            releaseLock.countDown();
            lockHolder.get(5, TimeUnit.SECONDS);
            assertEquals(200, pendingUpdate.get(10, TimeUnit.SECONDS).getResponse().getStatus());
        }
        assertTrue(Files.exists(memberWorkTree.resolve("src/New.java")));
    }

    // ---------- K12: discard ----------

    @Test
    void discardRestoresEditedFilesRemovesNewOnesAndIsLimitedToTheCallersScope() throws Exception {
        Files.writeString(memberWorkTree.resolve("src/App.java"), "edited\n");
        Files.createDirectories(memberWorkTree.resolve("src/extra"));
        Files.writeString(memberWorkTree.resolve("src/extra/New.java"), "class New {}\n");
        Files.delete(memberWorkTree.resolve("package.json"));

        discard("{\"paths\":[\"docs/guide.md\"]}").andExpect(status().isForbidden());
        discard("{\"paths\":[\"../outside\"]}").andExpect(status().isBadRequest());
        discard("{\"paths\":[\"src/Untouched.java\"]}").andExpect(status().isBadRequest());
        discard("{\"paths\":[]}").andExpect(status().isBadRequest());
        discard("{\"paths\":[\"src\"],\"force\":true}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for field(s): unknownFields"));
        assertEquals("edited\n", Files.readString(memberWorkTree.resolve("src/App.java")), "refused calls changed nothing");

        discard("{\"paths\":[\"src\",\"package.json\"]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.discardedFileCount").value(3))
                .andExpect(jsonPath("$.remainingChangeCount").value(0));

        assertEquals(APP_V1, Files.readString(memberWorkTree.resolve("src/App.java")));
        assertFalse(Files.exists(memberWorkTree.resolve("src/extra/New.java")));
        assertEquals("{}\n", Files.readString(memberWorkTree.resolve("package.json")));
        assertEquals(List.of(memberWorkspaceId + ": 3 files"), auditTargetsOf("WORKSPACE_CHANGES_DISCARDED"));
    }

    // ---------- K9: If-Match ----------

    @Test
    void savesWithIfMatchSucceedOnceAndAStaleVersionIsRefusedWithTheFileUntouched() throws Exception {
        MvcResult openedFile = mockMvc.perform(get("/api/v1/workspaces/{id}/files/content", memberWorkspaceId)
                        .param("path", "src/App.java"))
                .andExpect(status().isOk())
                .andReturn();
        String openedVersion = JsonPath.read(openedFile.getResponse().getContentAsString(), "$.version");
        assertEquals(64, openedVersion.length());
        assertEquals("\"" + openedVersion + "\"", openedFile.getResponse().getHeader("ETag"));

        saveFile("first save\n", "\"" + openedVersion + "\"", null).andExpect(status().isOk())
                .andExpect(header().exists("ETag"));
        saveFile("second save\n", "\"" + openedVersion + "\"", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("File changed since you opened it"));
        assertEquals("first save\n", Files.readString(memberWorkTree.resolve("src/App.java")), "file untouched");

        saveFile("body version save\n", null, openedVersion).andExpect(status().isConflict());
        saveFile("no precondition\n", null, null).andExpect(status().isOk());
        assertEquals("no precondition\n", Files.readString(memberWorkTree.resolve("src/App.java")),
                "no If-Match keeps the old behaviour");
    }

    @Test
    void ofTwoConcurrentSavesWithTheSameVersionExactlyOneWins() throws Exception {
        String openedVersion = JsonPath.read(mockMvc.perform(get("/api/v1/workspaces/{id}/files/content", memberWorkspaceId)
                .param("path", "src/App.java")).andReturn().getResponse().getContentAsString(), "$.version");
        try (ExecutorService editors = Executors.newFixedThreadPool(2)) {
            List<Future<MvcResult>> saves = editors.invokeAll(List.of(
                    () -> saveFile("editor A\n", "\"" + openedVersion + "\"", null).andReturn(),
                    () -> saveFile("editor B\n", "\"" + openedVersion + "\"", null).andReturn()));
            List<Integer> statuses = List.of(saves.get(0).get().getResponse().getStatus(),
                    saves.get(1).get().getResponse().getStatus());
            assertEquals(List.of(200, 409), statuses.stream().sorted().toList());
        }
    }

    @Test
    void auditTextsHoldNoCodeAndNoPathOutsideTheFolder() throws Exception {
        createOwnBranchAndCommit("src/App.java", "class App {\n    int value = 2;\n}\n");
        mirrorStandIn.pushFile("src/App.java", "class App {\n    int value = 3;\n}\n");
        mirrorStandIn.pushFile("docs/secret-plan.md", "not shared\n");
        update().andExpect(status().isConflict());

        for (String auditTarget : auditService.listProjectAuditEvents(sharedProjectId, 100).stream()
                .map(auditEvent -> auditEvent.auditTargetDescription()).toList()) {
            assertFalse(auditTarget.contains("value"), auditTarget);
            assertFalse(auditTarget.contains("secret-plan"), auditTarget);
            assertFalse(auditTarget.contains("docs/"), auditTarget);
        }
    }

    // ---------- helpers ----------

    private ResultActions update() throws Exception {
        return mockMvc.perform(post("/api/v1/workspaces/{id}/update-from-default-branch", memberWorkspaceId));
    }

    private ResultActions discard(String requestJson) throws Exception {
        return mockMvc.perform(post("/api/v1/workspaces/{id}/changes/discard", memberWorkspaceId)
                .contentType(MediaType.APPLICATION_JSON).content(requestJson));
    }

    private ResultActions saveFile(String content, String ifMatchHeader, String expectedVersion) throws Exception {
        String requestJson = expectedVersion == null
                ? "{\"content\":" + jsonString(content) + "}"
                : "{\"content\":" + jsonString(content) + ",\"expectedVersion\":\"" + expectedVersion + "\"}";
        var saveRequest = put("/api/v1/workspaces/{id}/files/content", memberWorkspaceId)
                .param("path", "src/App.java").contentType(MediaType.APPLICATION_JSON).content(requestJson);
        if (ifMatchHeader != null) {
            saveRequest.header("If-Match", ifMatchHeader);
        }
        return mockMvc.perform(saveRequest);
    }

    private static String jsonString(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    private void createOwnBranchAndCommit(String relativePath, String fileContent) throws Exception {
        mockMvc.perform(post("/api/v1/workspaces/{id}/branches", memberWorkspaceId)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"work\"}"))
                .andExpect(status().isCreated());
        Files.writeString(memberWorkTree.resolve(relativePath), fileContent);
        mockMvc.perform(post("/api/v1/workspaces/{id}/commits", memberWorkspaceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"member change\",\"paths\":[\"" + relativePath + "\"]}"))
                .andExpect(status().isCreated());
    }

    private String git(String... gitArguments) throws IOException {
        return LocalGitTestRepository.runGitInWorkspace(memberGitLocation, gitArguments);
    }

    private List<String> auditTargetsOf(String auditEventType) {
        return auditService.listProjectAuditEvents(sharedProjectId, 100).stream()
                .filter(auditEvent -> auditEventType.equals(auditEvent.auditEventType()))
                .map(auditEvent -> auditEvent.auditTargetDescription())
                .toList();
    }

    private static void awaitQuietly(CountDownLatch countDownLatch) {
        try {
            countDownLatch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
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
