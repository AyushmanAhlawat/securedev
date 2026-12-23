package com.securedev.backend.project;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccountService;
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
import org.springframework.web.client.RestClientException;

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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Feature K (B): the default branch always comes from GitHub, at connect and at reconnect. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ProjectDefaultBranchApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(999_500L);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private SharedProjectRepository sharedProjectRepository;

    @Autowired
    private AuditService auditService;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private String githubRepoName;

    @BeforeEach
    void signInAsRepoAdmin() {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        githubRepoName = "db-repo-" + uniqueSuffix;
        Long ownerUserAccountId = testTenants.owner(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(),
                "db-owner-" + uniqueSuffix, null).getUserAccountId();
        when(currentUserProvider.getCurrentUserAccountId()).thenReturn(ownerUserAccountId);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString()))
                .thenReturn("admin");
    }

    private ResultActions connect(String requestedDefaultBranch) throws Exception {
        return mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                .content("{\"githubRepoOwner\":\"db-org\",\"githubRepoName\":\"" + githubRepoName
                        + "\",\"defaultBranchName\":\"" + requestedDefaultBranch + "\"}"));
    }

    @Test
    void connectStoresGithubsDefaultBranchAndIgnoresTheRequestedOne() throws Exception {
        when(githubAppClient.getRepositoryDefaultBranch("db-org", githubRepoName, "test-token")).thenReturn("trunk");

        connect("main").andExpect(status().isCreated()).andExpect(jsonPath("$.defaultBranchName").value("trunk"));
    }

    @Test
    void anUnreadableOrInvalidDefaultBranchRefusesTheConnect() throws Exception {
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn(null);
        connect("main").andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("Could not read the repository's default branch from GitHub"));

        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("../evil");
        connect("main").andExpect(status().isBadGateway());

        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any()))
                .thenThrow(new RestClientException("GitHub said no"));
        connect("main").andExpect(status().isBadGateway());

        mockMvc.perform(get("/api/v1/projects")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void reconnectAdoptsARenamedDefaultBranchAndAuditsIt() throws Exception {
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        String projectJson = connect("main").andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        Long sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        SharedProject sharedProject = sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow();
        sharedProject.setSharedProjectStatus(SharedProjectStatus.APP_ACCESS_REMOVED);
        sharedProjectRepository.saveAndFlush(sharedProject);

        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("develop");
        connect("main").andExpect(jsonPath("$.defaultBranchName").value("develop"));

        List<String> branchChanges = auditService.listProjectAuditEvents(sharedProjectId, 20).stream()
                .filter(auditEvent -> "PROJECT_DEFAULT_BRANCH_CHANGED".equals(auditEvent.auditEventType()))
                .map(auditEvent -> auditEvent.auditTargetDescription())
                .toList();
        assertEquals(List.of("db-org/" + githubRepoName + ": main -> develop"), branchChanges);
        assertTrue(sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow().isActive());
    }
}
