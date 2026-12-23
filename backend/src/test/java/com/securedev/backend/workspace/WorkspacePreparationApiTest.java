package com.securedev.backend.workspace;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.git.WorkspaceGitLocation;
import com.securedev.backend.git.WorkspaceGitService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * NOT @Transactional on purpose: the worker only starts AFTER the request's commit.
 * Git and GitHub are mocked, so nothing is cloned and GitHub is never called.
 */
@SpringBootTest
@AutoConfigureMockMvc
class WorkspacePreparationApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(970_000L);
    private static final Path FAKE_REPOSITORY_MIRROR_PATH = Path.of("/securedev-test/fake-mirror.git");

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

    @Autowired
    private WorkspacePreparationEventListener workspacePreparationEventListener;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    @MockitoBean
    private RepositoryMirrorService repositoryMirrorService;

    @MockitoBean
    private WorkspaceGitService workspaceGitService;

    private UserAccount ownerUserAccount;
    private String githubRepoFullName;
    private Long sharedProjectId;

    /** Unique user + repo per test: rows are committed, so tests must not collide. */
    @BeforeEach
    void connectUniqueProject() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = testTenants.owner(companyId, 
                NEXT_GITHUB_USER_ID.incrementAndGet(), "e-owner-" + uniqueSuffix, null);
        when(currentUserProvider.getCurrentUserAccountId()).thenReturn(ownerUserAccount.getUserAccountId());

        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString()))
                .thenReturn("admin");
        when(repositoryMirrorService.ensureFreshRepositoryMirror(anyLong(), anyString(), anyString()))
                .thenReturn(FAKE_REPOSITORY_MIRROR_PATH);

        String githubRepoName = "e-repo-" + uniqueSuffix;
        githubRepoFullName = "e-owner/" + githubRepoName;
        String responseBody = mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"e-owner\",\"githubRepoName\":\"" + githubRepoName + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(responseBody, "$.sharedProjectId")).longValue();
    }

    // ---------- helpers ----------

    /** POST /workspaces; expects 202 + CREATING; returns the workspaceId. */
    private String openWorkspaceExpectingCreating() throws Exception {
        String responseBody = mockMvc.perform(post("/api/v1/workspaces")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sharedProjectId\":" + sharedProjectId + "}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("CREATING"))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(responseBody, "$.workspaceId");
    }

    /** Polls GET /workspaces/{id} (like a browser) until it leaves CREATING; max 10 s. */
    private String pollUntilPrepared(String workspaceId) throws Exception {
        for (int attempt = 0; attempt < 100; attempt++) {
            String responseBody = mockMvc.perform(get("/api/v1/workspaces/{id}", workspaceId))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String workspaceStatus = JsonPath.read(responseBody, "$.status");
            if (!WorkspaceStatus.CREATING.name().equals(workspaceStatus)) {
                return workspaceStatus;
            }
            Thread.sleep(100);
        }
        return WorkspaceStatus.CREATING.name();
    }

    private boolean hasRepositoryClonedAuditEvent(String workspaceId) {
        return auditService.listProjectAuditEvents(sharedProjectId, 50).stream()
                .anyMatch(auditEvent -> AuditEventType.REPOSITORY_CLONED.name().equals(auditEvent.auditEventType())
                        && (githubRepoFullName + " -> " + workspaceId).equals(auditEvent.auditTargetDescription()));
    }

    // ---------- tests ----------

    @Test
    void openReturns202CreatingThenBecomesReadyAndIsReused() throws Exception {
        String workspaceId = openWorkspaceExpectingCreating();

        assertEquals("READY", pollUntilPrepared(workspaceId));
        verify(repositoryMirrorService).ensureFreshRepositoryMirror(sharedProjectId, githubRepoFullName, "test-token");
        // The owner gets the whole repository (no sparse folder, so no read-only build files either).
        verify(workspaceGitService).cloneWorkspaceFromMirror(
                eq(FAKE_REPOSITORY_MIRROR_PATH), eq("main"), eq(githubRepoFullName),
                any(WorkspaceGitLocation.class), isNull(), eq(java.util.List.of()));
        assertTrue(hasRepositoryClonedAuditEvent(workspaceId));

        // Second open: same workspace, 200, no new preparation.
        mockMvc.perform(post("/api/v1/workspaces")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sharedProjectId\":" + sharedProjectId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.workspaceId").value(workspaceId))
                .andExpect(jsonPath("$.status").value("READY"));
        verify(repositoryMirrorService).ensureFreshRepositoryMirror(anyLong(), anyString(), anyString());
    }

    @Test
    void workerFailureMarksFailedAndOpeningAgainRetries() throws Exception {
        when(repositoryMirrorService.ensureFreshRepositoryMirror(anyLong(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("simulated git failure"));
        String workspaceId = openWorkspaceExpectingCreating();
        assertEquals("FAILED", pollUntilPrepared(workspaceId));

        // GitHub is back: opening again resets to CREATING (same id) and succeeds.
        // doReturn: when(...) would call the throwing stub.
        doReturn(FAKE_REPOSITORY_MIRROR_PATH).when(repositoryMirrorService)
                .ensureFreshRepositoryMirror(anyLong(), anyString(), anyString());
        assertEquals(workspaceId, openWorkspaceExpectingCreating());
        assertEquals("READY", pollUntilPrepared(workspaceId));
        assertTrue(hasRepositoryClonedAuditEvent(workspaceId));
    }

    @Test
    void startupMarksInterruptedCreatingWorkspacesFailedSoTheyCanBeRetried() throws Exception {
        // A workspace left CREATING by a server that stopped mid-clone (no worker is running for it).
        String workspaceId = "ws-int" + UUID.randomUUID().toString().substring(0, 5);
        workspaceRepository.save(new Workspace(workspaceId,
                sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(), ownerUserAccount,
                Path.of("workspaces", workspaceId).toAbsolutePath().toString()));

        workspacePreparationEventListener.onApplicationReady();

        mockMvc.perform(get("/api/v1/workspaces/{id}", workspaceId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"));
        assertEquals(workspaceId, openWorkspaceExpectingCreating());
        assertEquals("READY", pollUntilPrepared(workspaceId));
    }
}
