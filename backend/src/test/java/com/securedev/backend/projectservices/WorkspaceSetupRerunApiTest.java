package com.securedev.backend.projectservices;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.runtime.ServiceContainerSpecFactory;
import com.securedev.backend.runtime.WorkspaceContainerSpec;
import com.securedev.backend.terminal.RunningWorkspaceContainer;
import com.securedev.backend.terminal.WorkspaceContainerService;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature C2 Part 2 over the API: "Run setup again" (own workspace only; 409 without setup; 202 with the next
 * attempt; 429 with Retry-After through the global handler), and a service's failure reason surviving a restart.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(WorkspaceSetupRerunApiTest.FakeDockerConfiguration.class)
class WorkspaceSetupRerunApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;
    @Autowired
    private com.securedev.backend.company.CompanyFolders companyFolders;
    @Autowired
    private com.securedev.backend.company.CompanyContext companyContext;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(999_700L);

    @TestConfiguration
    static class FakeDockerConfiguration {
        @Bean
        @Primary
        FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime() {
            return new FakeWorkspaceContainerRuntime();
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private UserAccountService userAccountService;
    @Autowired private SharedProjectRepository sharedProjectRepository;
    @Autowired private WorkspaceRepository workspaceRepository;
    @Autowired private FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ProjectServicesService projectServicesService;
    @Autowired private ProjectServicesProperties projectServicesProperties;
    @Autowired private ServiceContainerSpecFactory serviceContainerSpecFactory;
    @Autowired private WorkspaceServiceFailureStore workspaceServiceFailureStore;

    @MockitoBean private CurrentUserProvider currentUserProvider;
    @MockitoBean private GithubAppClient githubAppClient;
    @MockitoBean private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;
    @MockitoBean private WorkspaceContainerService workspaceContainerService;

    private UserAccount ownerUserAccount;
    private UserAccount memberUserAccount;
    private UserAccount otherMemberUserAccount;
    private Long sharedProjectId;
    private String memberWorkspaceId;
    private String containerId;

    @BeforeEach
    void projectWithAMemberWorkspace() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = registerOwner("rr-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("rr-member-" + uniqueSuffix);
        otherMemberUserAccount = registerUser("rr-other-" + uniqueSuffix);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString())).thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        signInAs(ownerUserAccount);
        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"rr-org\",\"githubRepoName\":\"rr-repo-" + uniqueSuffix + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        for (UserAccount member : new UserAccount[] {memberUserAccount, otherMemberUserAccount}) {
            mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"githubLogin\":\"" + member.getGithubLogin() + "\",\"sharedFolderPath\":\"frontend\"}"))
                    .andExpect(status().isCreated());
        }
        memberWorkspaceId = "ws-rr" + uniqueSuffix;
        Path workTree = Files.createDirectories(Files.createTempDirectory("securedev-rerun-api").resolve(memberWorkspaceId));
        Workspace workspace = new Workspace(memberWorkspaceId, sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(),
                memberUserAccount, workTree.toString());
        workspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(workspace);
        containerId = fakeWorkspaceContainerRuntime.createContainer(new WorkspaceContainerSpec("securedev-" + memberWorkspaceId,
                "securedev-base:1", memberWorkspaceId, "1000:1000", "/workspace", List.of("sleep", "infinity"), List.of(),
                Map.of("managed-by", "securedev", "securedev.workspace-id", memberWorkspaceId), List.of(), Map.of(), "none",
                true, List.of("ALL"), List.of(), 1, 1, 1, 1));
        fakeWorkspaceContainerRuntime.startContainer(containerId);
        when(workspaceContainerService.ensureWorkspaceContainerRunning(any(), anyString()))
                .thenReturn(new RunningWorkspaceContainer(memberWorkspaceId, containerId, sharedProjectId));
    }

    @Test
    void onlyTheWorkspacesUserReRunsTheConfirmedSetupWithACooldown() throws Exception {
        signInAs(memberUserAccount);
        mockMvc.perform(post("/api/v1/workspaces/{id}/setup-runs", memberWorkspaceId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("This project has no confirmed setup commands to run."));

        signInAs(ownerUserAccount);
        mockMvc.perform(put("/api/v1/projects/{id}/services", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"services\":[],\"setup\":[\"cd frontend && npm install --secret-flag\"]}")).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/workspaces/{id}/setup-runs", memberWorkspaceId)).andExpect(status().isNotFound());
        signInAs(otherMemberUserAccount);
        mockMvc.perform(post("/api/v1/workspaces/{id}/setup-runs", memberWorkspaceId)).andExpect(status().isNotFound());

        signInAs(memberUserAccount);
        mockMvc.perform(post("/api/v1/workspaces/{id}/setup-runs", memberWorkspaceId))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.runReason").value("USER_REQUEST"));
        String state = awaitFinished();
        assertEquals("SUCCEEDED", state);
        mockMvc.perform(get("/api/v1/workspaces/{id}/setup-log", memberWorkspaceId))
                .andExpect(jsonPath("$.attemptNumber").value(1))
                .andExpect(jsonPath("$.log").value(org.hamcrest.Matchers.startsWith("Attempt 1, requested by the user\n")));

        mockMvc.perform(post("/api/v1/workspaces/{id}/setup-runs", memberWorkspaceId))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", org.hamcrest.Matchers.matchesPattern("[1-6]?[0-9]")))
                .andExpect(jsonPath("$.message").value("The setup was started again recently. Please wait before trying again."));

        List<String> audit = jdbcTemplate.queryForList("SELECT CONCAT(audit_event_type, ' ', audit_target_description) "
                + "FROM audit_events WHERE shared_project_id = ? AND audit_event_type LIKE 'WORKSPACE_SETUP%' ORDER BY audit_event_id",
                String.class, sharedProjectId);
        assertEquals(2, audit.size(), audit.toString());
        assertEquals("WORKSPACE_SETUP_RERUN_REQUESTED " + memberWorkspaceId + ": v1, attempt 1", audit.get(0));
        assertTrue(audit.get(1).startsWith("WORKSPACE_SETUP_COMPLETED " + memberWorkspaceId + ": v1, 1 commands, "), audit.get(1));
        assertTrue(audit.stream().noneMatch(entry -> entry.contains("npm") || entry.contains("secret-flag")), audit.toString());
    }

    @Test
    void aServicesFailureReasonSurvivesARestart() throws Exception {
        signInAs(ownerUserAccount);
        mockMvc.perform(put("/api/v1/projects/{id}/services", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"services\":[{\"name\":\"redis:7\"}]}")).andExpect(status().isOk());
        fakeWorkspaceContainerRuntime.failStartsOfService("redis");
        WorkspaceServicesRunnerImpl beforeRestart = new WorkspaceServicesRunnerImpl(projectServicesService,
                projectServicesProperties, serviceContainerSpecFactory, fakeWorkspaceContainerRuntime, workspaceServiceFailureStore,
                companyFolders, companyContext);
        beforeRestart.ensureWorkspaceServicesRunning(memberWorkspaceId, sharedProjectId, containerId, null);
        assertEquals("FAILED", beforeRestart.servicesStatus(memberWorkspaceId, sharedProjectId).services().getFirst().state());

        // A fresh runner (as after an app restart) reads the stored reason: FAILED, not NOT_STARTED.
        WorkspaceServicesRunnerImpl afterRestart = new WorkspaceServicesRunnerImpl(projectServicesService,
                projectServicesProperties, serviceContainerSpecFactory, fakeWorkspaceContainerRuntime, workspaceServiceFailureStore,
                companyFolders, companyContext);
        var status = afterRestart.servicesStatus(memberWorkspaceId, sharedProjectId).services().getFirst();
        assertEquals("FAILED", status.state());
        assertEquals(WorkspaceServicesRunnerImpl.NOT_STARTED_REASON, status.reason());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM workspace_service_failures WHERE workspace_id = ?",
                Integer.class, memberWorkspaceId));

        // Removing the workspace's services clears it (and a service that runs again clears its own reason).
        afterRestart.removeWorkspaceServices(memberWorkspaceId);
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM workspace_service_failures WHERE workspace_id = ?",
                Integer.class, memberWorkspaceId));
        assertEquals("NOT_STARTED", afterRestart.servicesStatus(memberWorkspaceId, sharedProjectId).services().getFirst().state());
    }

    private String awaitFinished() throws Exception {
        for (int poll = 0; poll < 100; poll++) {
            String json = mockMvc.perform(get("/api/v1/workspaces/{id}/setup-log", memberWorkspaceId))
                    .andReturn().getResponse().getContentAsString();
            String state = JsonPath.read(json, "$.state");
            if (!state.equals("RUNNING")) {
                return state;
            }
            Thread.sleep(50);
        }
        return "RUNNING";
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
