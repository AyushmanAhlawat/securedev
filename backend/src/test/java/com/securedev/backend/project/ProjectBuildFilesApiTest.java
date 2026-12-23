package com.securedev.backend.project;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.git.LocalGitTestRepository;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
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
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature I, Part 3 (I.10–I.12): read-only build files for folder members. Owner-only PUT with strict names;
 * existing member workspaces get them after the commit; members may read but not save or commit them.
 * NOT @Transactional: the workspace update runs after the build-files change commits.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(ProjectBuildFilesApiTest.LocalRemoteGitConfiguration.class)
class ProjectBuildFilesApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(997_000L);
    private static final String GITHUB_REPO_OWNER = "bf-org";
    private static final Path TEST_ROOT_DIRECTORY = createTestRootDirectory();

    /** The real git service, but "GitHub" is a local folder. */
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
    private AuditService auditService;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    /** Stands in for the GitHub mirror: these names exist as root files of the default branch. */
    @MockitoBean
    private RepositoryMirrorService repositoryMirrorService;

    private UserAccount ownerUserAccount;
    private UserAccount memberUserAccount;
    private Long sharedProjectId;
    private String memberWorkspaceId;
    private Path memberWorkTree;

    private static Path createTestRootDirectory() {
        try {
            return Files.createTempDirectory("securedev-build-files-test").toRealPath();
        } catch (IOException ioException) {
            throw new IllegalStateException(ioException);
        }
    }

    @AfterAll
    static void deleteTestRootDirectory() throws IOException {
        FileSystemUtils.deleteRecursively(TEST_ROOT_DIRECTORY);
    }

    @BeforeEach
    void connectProjectWithFolderMemberWorkspace() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = registerOwner("bf-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("bf-member-" + uniqueSuffix);
        signInAs(ownerUserAccount);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString()))
                .thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        when(repositoryMirrorService.hasRegularRootFileAtBranch(anyLong(), eq("main"), anyString()))
                .thenAnswer(invocation -> List.of("package.json", "Cargo.toml", "pnpm-lock.yaml")
                        .contains(invocation.<String>getArgument(2)));

        String githubRepoName = "bf-repo-" + uniqueSuffix;
        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"" + GITHUB_REPO_OWNER + "\",\"githubRepoName\":\"" + githubRepoName + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubLogin\":\"" + memberUserAccount.getGithubLogin() + "\",\"sharedFolderPath\":\"src\"}"))
                .andExpect(status().isCreated());

        LocalGitTestRepository remoteRepository = new LocalGitTestRepository(TEST_ROOT_DIRECTORY.resolve("remote"),
                GITHUB_REPO_OWNER + "/" + githubRepoName, TEST_ROOT_DIRECTORY.resolve("author-" + uniqueSuffix));
        remoteRepository.pushFile("src/App.java", "class App {}\n");
        remoteRepository.pushFile("package.json", "{\"name\":\"app\"}\n");
        remoteRepository.pushFile("Cargo.toml", "[package]\n");
        remoteRepository.pushFile("secret-config.yml", "not shared\n");
        memberWorkspaceId = "ws-bf" + uniqueSuffix;
        memberWorkTree = workspaceStorageLocator.workTreePathOf(memberWorkspaceId);
        workspaceGitService.cloneWorkspaceFromMirror(remoteRepository.bareRepositoryPath(), "main",
                GITHUB_REPO_OWNER + "/" + githubRepoName,
                workspaceStorageLocator.gitLocationOf(memberWorkspaceId, memberWorkTree), "src");
        Workspace memberWorkspace = new Workspace(memberWorkspaceId,
                sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(), memberUserAccount, memberWorkTree.toString());
        memberWorkspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(memberWorkspace);
    }

    @Test
    void ownerSetsBuildFilesAndTheMembersExistingWorkspaceGetsThem() throws Exception {
        assertEquals(List.of("src"), workTreeEntries());

        putBuildFiles("{\"fileNames\":[\"package.json\"]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileNames[0]").value("package.json"));

        assertEquals(List.of("package.json", "src"), workTreeEntries(), "applied to the existing member workspace");
        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/projects/{id}/build-files", sharedProjectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileNames[0]").value("package.json"));
        mockMvc.perform(get("/api/v1/workspaces/{id}/files", memberWorkspaceId))
                .andExpect(status().isOk());
        assertEquals(List.of("none -> package.json"), auditTargets("BUILD_FILES_CHANGED"));

        // Replacing the list swaps the files on disk.
        signInAs(ownerUserAccount);
        putBuildFiles("{\"fileNames\":[\"Cargo.toml\"]}").andExpect(status().isOk());
        assertEquals(List.of("Cargo.toml", "src"), workTreeEntries());
    }

    /** K-B2: only the name list changes (same owner), so the row itself was clean and updatedAt never moved. */
    @Test
    void updatedAtMovesOnEveryChangeOfTheListAndOnlyThen() throws Exception {
        Instant firstSave = updatedAtOf(putBuildFiles("{\"fileNames\":[\"package.json\"]}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        Thread.sleep(5);
        String secondJson = putBuildFiles("{\"fileNames\":[\"package.json\",\"Cargo.toml\"]}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        Instant secondSave = updatedAtOf(secondJson);
        assertTrue(secondSave.isAfter(firstSave), "an added name moves updatedAt");
        Thread.sleep(5);
        Instant reordered = updatedAtOf(putBuildFiles("{\"fileNames\":[\"Cargo.toml\",\"package.json\"]}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertTrue(reordered.isAfter(secondSave), "a new order is a change too");
        Thread.sleep(5);
        Instant unchanged = updatedAtOf(putBuildFiles("{\"fileNames\":[\"Cargo.toml\",\"package.json\"]}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(reordered, unchanged, "the same list again is not a change");

        String storedJson = mockMvc.perform(get("/api/v1/projects/{id}/build-files", sharedProjectId))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals(reordered, updatedAtOf(storedJson), "the stored value, not only the response");
        Thread.sleep(5);
        Instant removed = updatedAtOf(putBuildFiles("{\"fileNames\":[]}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertTrue(removed.isAfter(reordered), "removing every name moves updatedAt");
    }

    private static Instant updatedAtOf(String buildFilesJson) {
        return Instant.parse(JsonPath.read(buildFilesJson, "$.updatedAt"));
    }

    @Test
    void memberMayReadBuildFilesButNotSaveOrCommitThem() throws Exception {
        putBuildFiles("{\"fileNames\":[\"package.json\"]}").andExpect(status().isOk());
        signInAs(memberUserAccount);

        mockMvc.perform(get("/api/v1/workspaces/{id}/files/content", memberWorkspaceId).param("path", "package.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("{\"name\":\"app\"}\n"));
        mockMvc.perform(put("/api/v1/workspaces/{id}/files/content", memberWorkspaceId).param("path", "package.json")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"{}\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Build files are read-only for folder members"));
        mockMvc.perform(get("/api/v1/workspaces/{id}/files/content", memberWorkspaceId).param("path", "secret-config.yml"))
                .andExpect(status().is4xxClientError());

        // Changed in the terminal: listed (so the member sees it), but never committed.
        Files.writeString(memberWorkTree.resolve("package.json"), "{\"name\":\"changed\"}\n");
        Files.writeString(memberWorkTree.resolve("src/App.java"), "class App { int fixed; }\n");
        mockMvc.perform(get("/api/v1/workspaces/{id}/changes", memberWorkspaceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
        mockMvc.perform(post("/api/v1/workspaces/{id}/branches", memberWorkspaceId)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"fix\"}"))
                .andExpect(status().isCreated());
        commit("{\"message\":\"everything\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(
                        "Build files are read-only for folder members; commit your other files by path"));
        commit("{\"message\":\"build file\",\"paths\":[\"package.json\"]}")
                .andExpect(status().isForbidden());
        commit("{\"message\":\"only my folder\",\"paths\":[\"src/App.java\"]}")
                .andExpect(status().isCreated());
        assertTrue(auditTargets("ACCESS_DENIED").stream().anyMatch(target -> target.equals("read-only build file: package.json")));
    }

    @Test
    void onlyTheOwnerMayChangeBuildFilesAndNamesAreStrict() throws Exception {
        signInAs(memberUserAccount);
        putBuildFiles("{\"fileNames\":[\"package.json\"]}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Your role does not allow changing the build files"));

        signInAs(ownerUserAccount);
        for (String badBody : List.of("{\"fileNames\":[\"src/App.java\"]}", "{\"fileNames\":[\"../etc\"]}",
                "{\"fileNames\":[\"..\"]}", "{\"fileNames\":[\".git\"]}", "{\"fileNames\":[\".GIT\"]}",
                "{\"fileNames\":[\"a\\\\b\"]}", "{\"fileNames\":[\"\"]}", "{\"fileNames\":[null]}",
                "{\"fileNames\":[\"package.json\",\"package.json\"]}", "{\"fileNames\":[\"package.json\"],\"x\":1}")) {
            putBuildFiles(badBody).andExpect(status().isBadRequest());
        }
        StringBuilder twentyOneNames = new StringBuilder("{\"fileNames\":[");
        for (int nameIndex = 0; nameIndex < 21; nameIndex++) {
            twentyOneNames.append(nameIndex == 0 ? "" : ",").append("\"f").append(nameIndex).append("\"");
        }
        putBuildFiles(twentyOneNames.append("]}").toString()).andExpect(status().isBadRequest());
        putBuildFiles("{\"fileNames\":[\"README.md\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Not a file in the default branch: README.md"));

        assertTrue(auditTargets("BUILD_FILES_CHANGED").isEmpty(), "refused changes are not recorded");
        assertEquals(List.of("src"), workTreeEntries());
    }

    private ResultActions putBuildFiles(String requestJson) throws Exception {
        return mockMvc.perform(put("/api/v1/projects/{id}/build-files", sharedProjectId)
                .contentType(MediaType.APPLICATION_JSON).content(requestJson));
    }

    private ResultActions commit(String requestJson) throws Exception {
        return mockMvc.perform(post("/api/v1/workspaces/{id}/commits", memberWorkspaceId)
                .contentType(MediaType.APPLICATION_JSON).content(requestJson));
    }

    private List<String> workTreeEntries() throws IOException {
        try (Stream<Path> entries = Files.list(memberWorkTree)) {
            return entries.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    private List<String> auditTargets(String auditEventType) {
        return auditService.listProjectAuditEvents(sharedProjectId, 100).stream()
                .filter(auditEvent -> auditEventType.equals(auditEvent.auditEventType()))
                .map(auditEvent -> auditEvent.auditTargetDescription())
                .toList();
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
