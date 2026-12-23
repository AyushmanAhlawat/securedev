package com.securedev.backend.projectservices;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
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
 * Feature I3 (S.3–S.5): the owner confirms services; members see names only; repo files only ever PROPOSE;
 * compose import reports what it left out; env values never reach the audit log or the server log.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ProjectServicesApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(999_200L);
    private static final String DEV_VALUE = "mongodb://localhost:27017/app-" + UUID.randomUUID().toString().substring(0, 6);
    private static final String VALID_DEFINITION = """
            {"services":[{"name":"mongo:7","env":{"MONGO_INITDB_DATABASE":"app"}},{"name":"redis:7","alias":"cache"}],
             "env":{"MONGO_URI":"%s","REDIS_URL":"redis://localhost:6379"},
             "setup":["cd frontend && npm install"],
             "run":{"web":{"command":"npm run dev","port":5173}}}
            """.formatted(DEV_VALUE);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private AuditService auditService;

    @Autowired
    private ProjectServicesProposalService projectServicesProposalService;

    @Autowired
    private ProjectServicesService projectServicesService;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    @MockitoBean
    private RepositoryMirrorService repositoryMirrorService;

    private UserAccount ownerUserAccount;
    private UserAccount memberUserAccount;
    private UserAccount strangerUserAccount;
    private Long sharedProjectId;

    @BeforeEach
    void projectWithAMember() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = registerOwner("ps-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("ps-member-" + uniqueSuffix);
        strangerUserAccount = registerUser("ps-stranger-" + uniqueSuffix);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString())).thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        when(repositoryMirrorService.hasRepositoryMirror(anyLong())).thenReturn(true);
        when(repositoryMirrorService.readRootFileAtBranch(anyLong(), anyString(), anyString(), anyInt()))
                .thenReturn(Optional.empty());
        when(repositoryMirrorService.readFileAtBranch(anyLong(), anyString(), anyString(), anyInt()))
                .thenReturn(Optional.empty());

        signInAs(ownerUserAccount);
        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"ps-org\",\"githubRepoName\":\"ps-repo-" + uniqueSuffix + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubLogin\":\"" + memberUserAccount.getGithubLogin() + "\",\"sharedFolderPath\":\"frontend\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void ownerConfirmsMembersSeeNamesOnlyAndTheAuditHasCountsOnly(CapturedOutput capturedOutput) throws Exception {
        putServices(VALID_DEFINITION).andExpect(status().isOk())
                .andExpect(jsonPath("$.confirmed.version").value(1))
                .andExpect(jsonPath("$.confirmed.source").value("OWNER"))
                .andExpect(jsonPath("$.confirmed.services[0].image").value("mongo:7"))
                .andExpect(jsonPath("$.confirmed.services[0].port").value(27017))
                .andExpect(jsonPath("$.confirmed.services[1].alias").value("cache"))
                .andExpect(jsonPath("$.confirmed.env.MONGO_URI").value(DEV_VALUE))
                .andExpect(jsonPath("$.confirmed.setup[0]").value("cd frontend && npm install"))
                .andExpect(jsonPath("$.confirmed.run.web.port").value(5173));
        putServices(VALID_DEFINITION).andExpect(jsonPath("$.confirmed.version").value(2)); // every confirmation counts

        signInAs(memberUserAccount);
        String memberView = mockMvc.perform(get("/api/v1/projects/{id}/services", sharedProjectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.confirmed.services[0].alias").value("mongo"))
                .andExpect(jsonPath("$.confirmed.services[0].envKeys[0]").value("MONGO_INITDB_DATABASE"))
                .andExpect(jsonPath("$.confirmed.envKeys[0]").value("MONGO_URI"))
                .andReturn().getResponse().getContentAsString();
        assertFalse(memberView.contains(DEV_VALUE), "members never see values");
        assertFalse(memberView.contains("npm install"), "nor setup commands");
        assertFalse(memberView.contains("\"env\""), "nor env maps");
        putServices(VALID_DEFINITION).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Your role does not allow you to confirm project services"));
        signInAs(strangerUserAccount);
        mockMvc.perform(get("/api/v1/projects/{id}/services", sharedProjectId)).andExpect(status().isNotFound());

        List<String> auditTargets = auditTargetsOf("PROJECT_SERVICES_CHANGED");
        assertEquals(List.of("v2 confirmed: 2 services, 3 env values, 1 setup commands, 1 run commands",
                "v1 confirmed: 2 services, 3 env values, 1 setup commands, 1 run commands"), auditTargets);
        assertFalse(capturedOutput.getAll().contains(DEV_VALUE), "env values never logged");
    }

    @Test
    void invalidDefinitionsAreRefusedWithKeyNamesOnly() throws Exception {
        String refusal = putServices("""
                {"services":[{"name":"mongo:7","ports":["27017:27017"],"privileged":true}],
                 "env":{"AWS_KEY":"AKIAIOSFODNN7EXAMPLE"},"volumes":["/:/host"]}
                """).andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        String message = JsonPath.read(refusal, "$.message");
        assertTrue(message.contains("services[0].ports: not allowed in SecureDev"), message);
        assertTrue(message.contains("services[0].privileged: not allowed in SecureDev"), message);
        assertTrue(message.contains("volumes: not allowed in SecureDev"), message);
        assertTrue(message.contains("env.AWS_KEY: looks like a real secret"), message);
        assertFalse(refusal.contains("AKIAIOSFODNN7EXAMPLE"), "the value is never echoed");
        putServices("{\"services\":[{\"name\":\"nginx:latest\"}]}").andExpect(status().isBadRequest());
        assertTrue(auditTargetsOf("PROJECT_SERVICES_CHANGED").isEmpty(), "nothing was confirmed");
    }

    @Test
    void aRepositoryFileIsOnlyEverProposedNeverConfirmed() throws Exception {
        when(repositoryMirrorService.readFileAtBranch(eq(sharedProjectId), eq("main"),
                eq(".securedev/services.yaml"), anyInt())).thenReturn(Optional.of("""
                services:
                  - name: redis:7
                env:
                  REDIS_URL: redis://localhost:6379
                """));

        assertEquals(1, projectServicesProposalService.proposeServicesFromMirror(sharedProjectId, "main"));
        assertEquals(0, projectServicesProposalService.proposeServicesFromMirror(sharedProjectId, "main"), "unchanged");
        assertTrue(projectServicesService.findConfirmedProjectServices(sharedProjectId).isEmpty(), "never auto-confirmed");
        mockMvc.perform(get("/api/v1/projects/{id}/services", sharedProjectId))
                .andExpect(jsonPath("$.confirmed").doesNotExist())
                .andExpect(jsonPath("$.proposed.source").value("REPOSITORY"))
                .andExpect(jsonPath("$.proposed.services[0].image").value("redis:7"))
                .andExpect(jsonPath("$.proposed.env.REDIS_URL").value("redis://localhost:6379"));
        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/projects/{id}/services", sharedProjectId))
                .andExpect(jsonPath("$.proposed").doesNotExist());

        // The owner confirms exactly the proposal: the proposal is gone, the next identical read proposes nothing.
        signInAs(ownerUserAccount);
        putServices("{\"services\":[{\"name\":\"redis:7\"}],\"env\":{\"REDIS_URL\":\"redis://localhost:6379\"}}")
                .andExpect(jsonPath("$.proposed").doesNotExist());
        assertEquals(0, projectServicesProposalService.proposeServicesFromMirror(sharedProjectId, "main"));

        // A refused repo file shows its problems to the owner and never touches the confirmed version.
        when(repositoryMirrorService.readFileAtBranch(eq(sharedProjectId), eq("main"),
                eq(".securedev/services.yaml"), anyInt())).thenReturn(Optional.of("services:\n  - name: redis:7\n    privileged: true\n"));
        assertEquals(1, projectServicesProposalService.proposeServicesFromMirror(sharedProjectId, "main"));
        mockMvc.perform(get("/api/v1/projects/{id}/services", sharedProjectId))
                .andExpect(jsonPath("$.confirmed.version").value(1))
                .andExpect(jsonPath("$.proposed.problems[0]").value("services[0].privileged: not allowed in SecureDev"));
    }

    @Test
    void composeImportReturnsAProposalAndTheLeftOutReportWithoutStoringAnything() throws Exception {
        when(repositoryMirrorService.readRootFileAtBranch(eq(sharedProjectId), eq("main"), eq("docker-compose.yml"), anyInt()))
                .thenReturn(Optional.of("""
                        services:
                          mongo:
                            image: mongo:7
                            ports: ["27017:27017"]
                          web:
                            build: .
                        """));

        mockMvc.perform(post("/api/v1/projects/{id}/services/import-compose", sharedProjectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.composeFileName").value("docker-compose.yml"))
                .andExpect(jsonPath("$.proposal.services[0].image").value("mongo:7"))
                .andExpect(jsonPath("$.leftOut[0]").value("service mongo: ports: left out (services are reachable on localhost inside the workspace)"))
                .andExpect(jsonPath("$.leftOut[1]").value("service web: no image (build: is not supported)"));
        assertTrue(projectServicesService.findConfirmedProjectServices(sharedProjectId).isEmpty());
        signInAs(memberUserAccount);
        mockMvc.perform(post("/api/v1/projects/{id}/services/import-compose", sharedProjectId))
                .andExpect(status().isForbidden());
    }

    private ResultActions putServices(String definitionJson) throws Exception {
        return mockMvc.perform(put("/api/v1/projects/{id}/services", sharedProjectId)
                .contentType(MediaType.APPLICATION_JSON).content(definitionJson));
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
