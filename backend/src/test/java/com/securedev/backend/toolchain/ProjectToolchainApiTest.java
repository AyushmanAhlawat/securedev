package com.securedev.backend.toolchain;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature I (M.3): project toolchains. Owner only, approved versions only, resolved to exact versions and
 * installed by the (fake) installer container. NOT @Transactional: installs run on a background worker.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(ProjectToolchainApiTest.FakeDockerConfiguration.class)
class ProjectToolchainApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(996_000L);

    @TestConfiguration
    static class FakeDockerConfiguration {

        @Bean
        @Primary
        FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime() {
            return new FakeWorkspaceContainerRuntime();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private AuditService auditService;

    @Autowired
    private WorkspaceContainerRuntime workspaceContainerRuntime;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private UserAccount ownerUserAccount;
    private UserAccount memberUserAccount;
    private Long sharedProjectId;

    @BeforeEach
    void connectProjectWithMember() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = registerOwner("tc-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("tc-member-" + uniqueSuffix);
        signInAs(ownerUserAccount);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString()))
                .thenReturn("admin");
        FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime = (FakeWorkspaceContainerRuntime) workspaceContainerRuntime;
        fakeWorkspaceContainerRuntime.setLatestVersion("node@22", "22.24.0");
        fakeWorkspaceContainerRuntime.setLatestVersion("pnpm@9", "9.15.9");
        fakeWorkspaceContainerRuntime.setLatestVersion("node@20", "21.0.0"); // a broken resolver answer

        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"tc-org\",\"githubRepoName\":\"tc-repo-" + uniqueSuffix + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubLogin\":\"" + memberUserAccount.getGithubLogin()
                                + "\",\"sharedFolderPath\":\"src\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void membersSeeTheApprovedListAndOnlyTheOwnerMayChangeIt() throws Exception {
        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/projects/{id}/toolchains", sharedProjectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.confirmed").isEmpty())
                .andExpect(jsonPath("$.proposed").isEmpty())
                .andExpect(jsonPath("$.toolchainReady").value(true))
                .andExpect(jsonPath("$.approvedVersions.node[2]").value("22"))
                .andExpect(jsonPath("$.approvedVersions.rust[0]").value("stable"));
        putToolchains("{\"toolchains\":[{\"tool\":\"node\",\"version\":\"22\"}],\"tauriImageEnabled\":false}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Your role does not allow changing the toolchains"));

        signInAs(registerUser("tc-stranger-" + UUID.randomUUID().toString().substring(0, 8)));
        mockMvc.perform(get("/api/v1/projects/{id}/toolchains", sharedProjectId))
                .andExpect(status().isNotFound());
    }

    @Test
    void onlyApprovedSupportedVersionsAreAccepted() throws Exception {
        putToolchains("{\"toolchains\":[{\"tool\":\"node\",\"version\":\"23\"}],\"tauriImageEnabled\":false}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("This node version is not approved"));
        putToolchains("{\"toolchains\":[{\"tool\":\"node\",\"version\":\"latest\"}],\"tauriImageEnabled\":false}")
                .andExpect(status().isBadRequest());
        putToolchains("{\"toolchains\":[{\"tool\":\"node\",\"version\":\"220\"}],\"tauriImageEnabled\":false}")
                .andExpect(status().isBadRequest());
        putToolchains("{\"toolchains\":[{\"tool\":\"python\",\"version\":\"3\"}],\"tauriImageEnabled\":false}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Unsupported tool"));
        putToolchains("{\"toolchains\":[{\"tool\":\"asdf:node\",\"version\":\"22\"}],\"tauriImageEnabled\":false}")
                .andExpect(status().isBadRequest());
        putToolchains("{\"toolchains\":[{\"tool\":\"node\",\"version\":\"22\"},{\"tool\":\"node\",\"version\":\"22\"}],"
                + "\"tauriImageEnabled\":false}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Each tool may be listed once"));
        putToolchains("{\"toolchains\":[],\"tauriImageEnabled\":false,\"installScript\":\"curl x | sh\"}")
                .andExpect(status().isBadRequest());
        putToolchains("{\"toolchains\":[{\"tool\":\"node\",\"version\":\"22\",\"url\":\"https://x\"}],\"tauriImageEnabled\":false}")
                .andExpect(status().isBadRequest());
        // The resolver answered 21.0.0 for "20": outside the request, refused.
        putToolchains("{\"toolchains\":[{\"tool\":\"node\",\"version\":\"20\"}],\"tauriImageEnabled\":false}")
                .andExpect(status().isServiceUnavailable());
        // No answer from the resolver for yarn 4.
        putToolchains("{\"toolchains\":[{\"tool\":\"yarn\",\"version\":\"4\"}],\"tauriImageEnabled\":false}")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("Could not resolve toolchain versions right now. Please try again later."));

        assertTrue(auditTargetsOf("PROJECT_TOOLCHAINS_CHANGED").isEmpty(), "refused changes are not recorded");
    }

    @Test
    void ownerConfirmsVersionsWhichAreResolvedInstalledAndAudited() throws Exception {
        putToolchains("{\"toolchains\":[{\"tool\":\"node\",\"version\":\"22\"},{\"tool\":\"pnpm\",\"version\":\"9\"}],"
                + "\"tauriImageEnabled\":false}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.confirmed[0].tool").value("node"))
                .andExpect(jsonPath("$.confirmed[0].requestedVersion").value("22"))
                .andExpect(jsonPath("$.confirmed[0].exactVersion").value("22.24.0"))
                .andExpect(jsonPath("$.confirmed[1].exactVersion").value("9.15.9"))
                .andExpect(jsonPath("$.confirmed[0].confirmedByUserAccountId").value(ownerUserAccount.getUserAccountId()));

        signInAs(memberUserAccount);
        String readyJson = awaitToolchainReady();
        assertEquals("READY", JsonPath.read(readyJson, "$.confirmed[0].installState"));
        assertEquals("READY", JsonPath.read(readyJson, "$.confirmed[1].installState"));

        List<String> toolchainChanges = auditTargetsOf("PROJECT_TOOLCHAINS_CHANGED");
        assertEquals(List.of("none -> node@22.24.0, pnpm@9.15.9, tauri off -> off"), toolchainChanges);
    }

    private String awaitToolchainReady() throws Exception {
        for (int attempt = 0; attempt < 200; attempt++) {
            String toolchainsJson = mockMvc.perform(get("/api/v1/projects/{id}/toolchains", sharedProjectId))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            if (Boolean.TRUE.equals(JsonPath.read(toolchainsJson, "$.toolchainReady"))) {
                return toolchainsJson;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("toolchain never became ready");
    }

    private ResultActions putToolchains(String requestJson) throws Exception {
        return mockMvc.perform(put("/api/v1/projects/{id}/toolchains", sharedProjectId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestJson));
    }

    private List<String> auditTargetsOf(String auditEventType) {
        return auditService.listProjectAuditEvents(sharedProjectId, 50).stream()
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
