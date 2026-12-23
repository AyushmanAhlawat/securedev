package com.securedev.backend.projectservices;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature I3 (S.12 + services status): the setup log is readable by the workspace's user and the project owner
 * only; the services status by the workspace's user only; both never cached. In-memory Docker.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(WorkspaceSetupApiTest.FakeDockerConfiguration.class)
class WorkspaceSetupApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(999_100L);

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
    private SharedProjectRepository sharedProjectRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceSetupRunRepository workspaceSetupRunRepository;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private UserAccount ownerUserAccount;
    private UserAccount memberUserAccount;
    private UserAccount otherMemberUserAccount;
    private UserAccount strangerUserAccount;
    private Long sharedProjectId;
    private String memberWorkspaceId;

    @BeforeEach
    void projectWithAMemberWorkspace() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = registerOwner("sl-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("sl-member-" + uniqueSuffix);
        otherMemberUserAccount = registerUser("sl-other-" + uniqueSuffix);
        strangerUserAccount = registerUser("sl-stranger-" + uniqueSuffix);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString())).thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");

        signInAs(ownerUserAccount);
        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"sl-org\",\"githubRepoName\":\"sl-repo-" + uniqueSuffix + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        for (UserAccount member : new UserAccount[] {memberUserAccount, otherMemberUserAccount}) {
            mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"githubLogin\":\"" + member.getGithubLogin() + "\",\"sharedFolderPath\":\"frontend\"}"))
                    .andExpect(status().isCreated());
        }
        memberWorkspaceId = "ws-sl" + uniqueSuffix;
        Path workTree = Files.createDirectories(Files.createTempDirectory("securedev-setup-api").resolve(memberWorkspaceId));
        Workspace workspace = new Workspace(memberWorkspaceId, sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(),
                memberUserAccount, workTree.toString());
        workspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(workspace);
    }

    @Test
    void theWorkspacesUserAndTheProjectOwnerReadTheSetupLogNobodyElse() throws Exception {
        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/setup-log", memberWorkspaceId))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.state").value("NONE"));

        WorkspaceSetupRun setupRun = new WorkspaceSetupRun(companyId, memberWorkspaceId, sharedProjectId);
        setupRun.start(1, 1, Instant.now());
        setupRun.finish(WorkspaceSetupState.SUCCEEDED, null, 0, "▶ setup command 1 of 1\nadded 65 packages\n", false, Instant.now());
        workspaceSetupRunRepository.save(setupRun);

        mockMvc.perform(get("/api/v1/workspaces/{id}/setup-log", memberWorkspaceId))
                .andExpect(jsonPath("$.state").value("SUCCEEDED"))
                .andExpect(jsonPath("$.log").value("▶ setup command 1 of 1\nadded 65 packages\n"));
        signInAs(ownerUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/setup-log", memberWorkspaceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"));
        signInAs(otherMemberUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/setup-log", memberWorkspaceId)).andExpect(status().isNotFound());
        signInAs(strangerUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/setup-log", memberWorkspaceId)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/workspaces/{id}/setup-log", "ws-doesnotexist")).andExpect(status().isNotFound());
    }

    @Test
    void onlyTheWorkspacesUserSeesTheServicesStatus() throws Exception {
        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/services-status", memberWorkspaceId))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.workspaceId").value(memberWorkspaceId))
                .andExpect(jsonPath("$.services").isEmpty());
        signInAs(ownerUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/services-status", memberWorkspaceId)).andExpect(status().isNotFound());
        signInAs(otherMemberUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/services-status", memberWorkspaceId)).andExpect(status().isNotFound());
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
