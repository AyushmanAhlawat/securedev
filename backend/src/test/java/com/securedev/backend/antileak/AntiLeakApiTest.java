package com.securedev.backend.antileak;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.audit.dto.AuditEventResponse;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.workspace.Workspace;
import com.securedev.backend.workspace.WorkspaceRepository;
import com.securedev.backend.workspace.WorkspaceStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Feature H, Part 3: project anti-leak settings, workspace policy and browser security events. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AntiLeakApiTest {

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;
    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(995_000L);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private SharedProjectRepository sharedProjectRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private AuditService auditService;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private String uniqueSuffix;
    private UserAccount ownerUserAccount;
    private UserAccount memberUserAccount;
    private Long sharedProjectId;
    private String memberWorkspaceId;

    @BeforeEach
    void connectProjectWithMember() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = registerOwner("al-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("al-member-" + uniqueSuffix);
        signInAs(ownerUserAccount);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString()))
                .thenReturn("admin");

        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"al-org\",\"githubRepoName\":\"al-repo-" + uniqueSuffix + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubLogin\":\"" + memberUserAccount.getGithubLogin()
                                + "\",\"sharedFolderPath\":\"src\"}"))
                .andExpect(status().isCreated());

        // These routes only need a READY workspace row (no git work happens).
        memberWorkspaceId = "ws-al" + uniqueSuffix;
        Workspace memberWorkspace = new Workspace(memberWorkspaceId,
                sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(), memberUserAccount,
                Path.of("workspaces", memberWorkspaceId).toAbsolutePath().toString());
        memberWorkspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(memberWorkspace);
    }

    // ---------- settings (H10) ----------

    @Test
    void settingsStartAtTheDefaultsAndOnlyTheOwnerCanChangeThem() throws Exception {
        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/projects/{id}/anti-leak-settings", sharedProjectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.copyLineLimit").value(10))
                .andExpect(jsonPath("$.watermarkEnabled").value(true))
                .andExpect(jsonPath("$.updatedAt").value(nullValue()));
        putSettings("{\"copyLineLimit\":200,\"watermarkEnabled\":false}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Your role does not allow changing the anti-leak settings"));

        signInAs(ownerUserAccount);
        putSettings("{\"copyLineLimit\":5,\"watermarkEnabled\":true}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.copyLineLimit").value(5));
        putSettings("{\"copyLineLimit\":0,\"watermarkEnabled\":false}")
                .andExpect(status().isOk());

        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/projects/{id}/anti-leak-settings", sharedProjectId))
                .andExpect(jsonPath("$.copyLineLimit").value(0))
                .andExpect(jsonPath("$.watermarkEnabled").value(false));

        List<String> settingsChanges = auditTargetsOf("ANTI_LEAK_SETTINGS_CHANGED");
        assertTrue(settingsChanges.contains("copyLineLimit 10 -> 5"), settingsChanges.toString());
        assertTrue(settingsChanges.contains("copyLineLimit 5 -> 0, watermark on -> off"), settingsChanges.toString());
        assertEquals(2, settingsChanges.size(), "the member's refused PUT is not recorded as a change");
    }

    @Test
    void settingsAreValidated() throws Exception {
        for (String invalidBody : List.of("{\"copyLineLimit\":-1,\"watermarkEnabled\":true}",
                "{\"copyLineLimit\":201,\"watermarkEnabled\":true}",
                "{\"watermarkEnabled\":true}",
                "{\"copyLineLimit\":5}",
                "{\"copyLineLimit\":\"lots\",\"watermarkEnabled\":true}",
                "{\"copyLineLimit\":5,\"watermarkEnabled\":true,\"extra\":1}")) {
            putSettings(invalidBody).andExpect(status().isBadRequest());
        }
        putSettings("{\"copyLineLimit\":201,\"watermarkEnabled\":true}")
                .andExpect(jsonPath("$.message").value("Invalid value for field(s): copyLineLimit"));

        signInAs(registerUser("al-stranger-" + uniqueSuffix));
        mockMvc.perform(get("/api/v1/projects/{id}/anti-leak-settings", sharedProjectId))
                .andExpect(status().isNotFound());
    }

    // ---------- the project's Anti-leak tab (workspace polish Step 3) ----------

    @Test
    void theTabShowsWhatTheServerDecidesAndOnlyProjectSettingsManagersMayEdit() throws Exception {
        mockMvc.perform(get("/api/v1/projects/{id}/anti-leak-settings", sharedProjectId))
                .andExpect(jsonPath("$.canEdit").value(true))
                .andExpect(jsonPath("$.bulkReadDetectionEnabled").value(true))
                .andExpect(jsonPath("$.bulkReadThreshold").value(200))
                .andExpect(jsonPath("$.alwaysOn").value(org.hamcrest.Matchers.contains("NO_DOWNLOADS", "FILES_STAY_ON_SERVER",
                        "GIT_ISOLATION", "SERVER_READ_LIMITS", "AUDIT_LOGGING")))
                .andExpect(jsonPath("$.comingLater").value(org.hamcrest.Matchers.contains("BLUR_ON_FOCUS_LOSS", "SCREENSHOT_DETECTION")));
        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/projects/{id}/anti-leak-settings", sharedProjectId)).andExpect(jsonPath("$.canEdit").value(false));
        jdbcTemplate.update("UPDATE user_accounts SET company_role = 'VIEWER' WHERE user_account_id = ?", memberUserAccount.getUserAccountId());
        mockMvc.perform(get("/api/v1/projects/{id}/anti-leak-settings", sharedProjectId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.canEdit").value(false));
        putSettings("{\"copyLineLimit\":3,\"watermarkEnabled\":true}").andExpect(status().isForbidden());
        // An admin who is not a member of the project: the settings need membership (O3-G3).
        UserAccount admin = registerUser("al-admin-" + uniqueSuffix);
        jdbcTemplate.update("UPDATE user_accounts SET company_role = 'ADMIN' WHERE user_account_id = ?", admin.getUserAccountId());
        signInAs(admin);
        mockMvc.perform(get("/api/v1/projects/{id}/anti-leak-settings", sharedProjectId)).andExpect(status().isNotFound());
    }

    @Test
    void bulkReadDetectionIsAProjectSettingAuditedOldToNew() throws Exception {
        putSettings("{\"copyLineLimit\":10,\"watermarkEnabled\":true,\"bulkReadDetectionEnabled\":false,\"bulkReadThreshold\":50}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bulkReadDetectionEnabled").value(false))
                .andExpect(jsonPath("$.bulkReadThreshold").value(50));
        putSettings("{\"copyLineLimit\":10,\"watermarkEnabled\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.bulkReadThreshold").value(50)); // left out = kept
        for (String invalid : List.of("{\"copyLineLimit\":10,\"watermarkEnabled\":true,\"bulkReadThreshold\":9}",
                "{\"copyLineLimit\":10,\"watermarkEnabled\":true,\"bulkReadThreshold\":10001}",
                "{\"copyLineLimit\":10,\"watermarkEnabled\":true,\"bulkReadDetectionEnabled\":\"maybe\"}")) {
            putSettings(invalid).andExpect(status().isBadRequest());
        }
        assertEquals(List.of("bulk-read detection on -> off, bulk-read threshold 200 -> 50"),
                auditTargetsOf("ANTI_LEAK_SETTINGS_CHANGED"), "only what changed; an unchanged save records nothing");
        // The alert to the members (written after the commit) is checked in AlertsApiTest: this class rolls back.
    }

    // ---------- workspace policy (H11) ----------

    @Test
    void policyCarriesTheProjectSettingsAndTheCallersOwnLogin() throws Exception {
        signInAs(ownerUserAccount);
        putSettings("{\"copyLineLimit\":5,\"watermarkEnabled\":true}").andExpect(status().isOk());

        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/anti-leak-policy", memberWorkspaceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.copyLineLimit").value(5))
                .andExpect(jsonPath("$.watermarkEnabled").value(true))
                .andExpect(jsonPath("$.watermarkText").value(matchesPattern(
                        "^" + memberUserAccount.getGithubLogin() + " · \\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z$")));

        // Someone else's workspace stays hidden, like on every other workspace route.
        signInAs(ownerUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/anti-leak-policy", memberWorkspaceId))
                .andExpect(status().isNotFound());

        putSettings("{\"copyLineLimit\":5,\"watermarkEnabled\":false}").andExpect(status().isOk());
        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/anti-leak-policy", memberWorkspaceId))
                .andExpect(jsonPath("$.watermarkEnabled").value(false))
                .andExpect(jsonPath("$.watermarkText").value(nullValue()));

        // BS-B1: a password account (no GitHub login) gets its name, never "null".
        memberUserAccount.unlinkGithubIdentity();
        signInAs(ownerUserAccount);
        putSettings("{\"copyLineLimit\":5,\"watermarkEnabled\":true}").andExpect(status().isOk());
        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/anti-leak-policy", memberWorkspaceId))
                .andExpect(jsonPath("$.watermarkText").value(matchesPattern("^(?!null).+ · \\d{4}-.*Z$")));
    }

    // ---------- browser security events (H12) ----------

    @Test
    void securityEventIsAcceptedAndAuditedWithTypeAndCountOnly() throws Exception {
        signInAs(memberUserAccount);
        postSecurityEvent("{\"type\":\"COPY_BLOCKED\",\"count\":3}")
                .andExpect(status().isAccepted());
        postSecurityEvent("{\"type\":\"DEVTOOLS_OPENED\",\"count\":1}")
                .andExpect(status().isAccepted());

        List<String> browserEvents = auditTargetsOf("BROWSER_SECURITY_EVENT");
        assertTrue(browserEvents.containsAll(List.of("COPY_BLOCKED x3", "DEVTOOLS_OPENED x1")), browserEvents.toString());
    }

    @Test
    void securityEventsRejectUnknownTypesBadCountsAndExtraFields() throws Exception {
        signInAs(memberUserAccount);
        for (String invalidBody : List.of("{\"type\":\"SCREENSHOT_TAKEN\",\"count\":1}",
                "{\"type\":\"COPY_BLOCKED\",\"count\":0}",
                "{\"type\":\"COPY_BLOCKED\",\"count\":1001}",
                "{\"count\":1}",
                "{\"type\":\"COPY_BLOCKED\"}",
                "{\"type\":\"COPY_BLOCKED\",\"count\":1,\"copiedText\":\"class Secret {}\"}",
                "not json")) {
            postSecurityEvent(invalidBody).andExpect(status().isBadRequest());
        }
        assertTrue(auditTargetsOf("BROWSER_SECURITY_EVENT").isEmpty(), "nothing recorded for bad requests");
        String extraFieldResponse = postSecurityEvent(
                "{\"type\":\"COPY_BLOCKED\",\"count\":1,\"copiedText\":\"class Secret {}\"}")
                .andReturn().getResponse().getContentAsString();
        assertFalse(extraFieldResponse.contains("Secret"), "rejected values are never echoed");

        signInAs(ownerUserAccount);
        postSecurityEvent("{\"type\":\"COPY_BLOCKED\",\"count\":1}")
                .andExpect(status().isNotFound());
    }

    @Test
    void securityEventsAreRateLimitedPerUser() throws Exception {
        signInAs(memberUserAccount);
        for (int reportIndex = 0; reportIndex < 30; reportIndex++) {
            postSecurityEvent("{\"type\":\"FOCUS_LOST\",\"count\":1}").andExpect(status().isAccepted());
        }
        postSecurityEvent("{\"type\":\"FOCUS_LOST\",\"count\":1}")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value(WorkspaceSecurityEventServiceImpl.TOO_MANY_REPORTS_MESSAGE));
        assertEquals(30, auditTargetsOf("BROWSER_SECURITY_EVENT").size());
    }

    // ---------- helpers ----------

    private UserAccount registerUser(String githubLogin) {
        return testTenants.user(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(), githubLogin, null);
    }

    private UserAccount registerOwner(String githubLogin) {
        return testTenants.owner(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(), githubLogin, null);
    }

    private void signInAs(UserAccount userAccount) {
        when(currentUserProvider.getCurrentUserAccountId()).thenReturn(userAccount.getUserAccountId());
    }

    private ResultActions putSettings(String jsonBody) throws Exception {
        return mockMvc.perform(put("/api/v1/projects/{id}/anti-leak-settings", sharedProjectId)
                .contentType(MediaType.APPLICATION_JSON).content(jsonBody));
    }

    private ResultActions postSecurityEvent(String jsonBody) throws Exception {
        return mockMvc.perform(post("/api/v1/workspaces/{id}/security-events", memberWorkspaceId)
                .contentType(MediaType.APPLICATION_JSON).content(jsonBody));
    }

    private List<String> auditTargetsOf(String auditEventType) {
        return auditService.listProjectAuditEvents(sharedProjectId, 200).stream()
                .filter(auditEvent -> auditEventType.equals(auditEvent.auditEventType()))
                .map(AuditEventResponse::auditTargetDescription)
                .toList();
    }
}
