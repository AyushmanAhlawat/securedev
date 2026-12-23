package com.securedev.backend.isolation;

import com.securedev.backend.alert.AlertService;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.company.CompanyFolders;
import com.securedev.backend.company.TestTenants;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.githubwebhook.MirrorRefreshRequestOutcome;
import com.securedev.backend.githubwebhook.RepositoryMirrorRefreshCoordinator;
import com.securedev.backend.isolation.TwoCompanyFixture.CompanyWorld;
import com.securedev.backend.preview.OpenPreview;
import com.securedev.backend.preview.PreviewAccessStore;
import com.securedev.backend.preview.PreviewAuthorization;
import com.securedev.backend.preview.PreviewGrant;
import com.securedev.backend.preview.PreviewRegistry;
import com.securedev.backend.preview.PreviewService;
import com.securedev.backend.project.ProjectMemberRepository;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.terminal.RunningWorkspaceContainer;
import com.securedev.backend.terminal.TerminalSessionTicketService;
import com.securedev.backend.terminal.TerminalTicketGrant;
import com.securedev.backend.terminal.WorkspaceContainerService;
import com.securedev.backend.workspace.WorkspaceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature O5: what is not an endpoint — company folders, GitHub webhooks (B's deliveries never touch A, even for a
 * repository of the same name), terminal and preview tickets (A's never open anything of B's). Containers, networks
 * and Docker labels: {@link CompanyDockerSeparationDockerTest}.
 */
@SpringBootTest
@AutoConfigureMockMvc
class CompanySeparationTest {

    private static final Path ROOT = TwoCompanyFixture.createRootDirectory();

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TestTenants testTenants;
    @Autowired private SharedProjectRepository sharedProjectRepository;
    @Autowired private ProjectMemberRepository projectMemberRepository;
    @Autowired private WorkspaceRepository workspaceRepository;
    @Autowired private UserSessionService userSessionService;
    @Autowired private AlertService alertService;
    @Autowired private AuditService auditService;
    @Autowired private CompanyContext companyContext;
    @Autowired private CompanyFolders companyFolders;
    @Autowired private PreviewAccessStore previewAccessStore;
    @Autowired private PreviewRegistry previewRegistry;
    @Autowired private PreviewService previewService;
    @Autowired private TerminalSessionTicketService terminalSessionTicketService;
    @org.springframework.beans.factory.annotation.Value("${github.webhook.secret}") private String webhookSecret;

    @MockitoBean private GithubAppClient githubAppClient;
    @MockitoBean private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;
    @MockitoBean private RepositoryMirrorRefreshCoordinator repositoryMirrorRefreshCoordinator;
    @MockitoBean private WorkspaceContainerService workspaceContainerService;

    private TwoCompanyFixture fixture;
    private CompanyWorld companyA;
    private CompanyWorld companyB;

    @BeforeEach
    void twoCompaniesWithTheSameRepository() throws Exception {
        fixture = new TwoCompanyFixture(mockMvc, jdbcTemplate, testTenants, sharedProjectRepository,
                projectMemberRepository, workspaceRepository, userSessionService, alertService, auditService,
                companyContext, ROOT);
        String repoOwner = "shared-" + UUID.randomUUID().toString().substring(0, 6);
        companyA = fixture.build("a", repoOwner, "repo");
        companyB = fixture.build("b", repoOwner, "repo");
        when(repositoryMirrorRefreshCoordinator.requestRefresh(anyLong(), any())).thenReturn(MirrorRefreshRequestOutcome.RAN);
    }

    // ---------- folders ----------

    @Test
    void everyCompanyFolderIsItsOwn() {
        for (String kind : List.of(CompanyFolders.WORKSPACES, CompanyFolders.GIT_WORKSPACE_STORES, CompanyFolders.GIT_MIRRORS,
                CompanyFolders.WORKSPACE_CACHES, CompanyFolders.SERVICE_DATA)) {
            Path folderOfA = companyFolders.folderOf(companyA.companyId(), kind);
            Path folderOfB = companyFolders.folderOf(companyB.companyId(), kind);
            assertEquals(companyFolders.dataRootDirectory().resolve(companyA.companyId().toString()).resolve(kind), folderOfA);
            assertFalse(folderOfA.startsWith(folderOfB) || folderOfB.startsWith(folderOfA), kind);
            Path currentOfB = companyContext.callAs(companyB.companyId(), () -> companyFolders.currentCompanyFolderOf(kind));
            assertEquals(folderOfB, currentOfB, kind);
        }
    }

    // ---------- webhooks ----------

    @Test
    void webhooksForBsInstallationNeverTouchA() throws Exception {
        Map<String, Integer> companyARows = fixture.rowCounts(companyA.companyId());
        String repoFullName = companyB.project().getGithubRepoFullName();
        Long installationOfB = companyB.installationId();

        deliver("push", "{\"ref\":\"refs/heads/main\",\"before\":\"" + "1".repeat(40) + "\",\"after\":\"" + "2".repeat(40)
                + "\",\"repository\":{\"full_name\":\"" + repoFullName + "\",\"default_branch\":\"main\"},"
                + "\"installation\":{\"id\":" + installationOfB + "}}");
        verify(repositoryMirrorRefreshCoordinator).requestRefresh(eq(companyB.project().getSharedProjectId()), any());
        verify(repositoryMirrorRefreshCoordinator, never()).requestRefresh(eq(companyA.project().getSharedProjectId()), any());

        deliver("installation_repositories", "{\"action\":\"removed\",\"installation\":{\"id\":" + installationOfB
                + "},\"repositories_removed\":[{\"full_name\":\"" + repoFullName + "\"}],\"repositories_added\":[]}");
        assertEquals("APP_ACCESS_REMOVED", projectStatusOf(companyB));
        assertEquals("ACTIVE", projectStatusOf(companyA));

        deliver("installation", "{\"action\":\"suspend\",\"installation\":{\"id\":" + installationOfB + "}}");
        assertEquals("ACTIVE", projectStatusOf(companyA));
        assertEquals("ACTIVE", jdbcTemplate.queryForObject("SELECT installation_status FROM github_installations WHERE "
                + "github_installation_id = ?", String.class, companyA.installationId()));

        assertEquals(companyARows, fixture.rowCounts(companyA.companyId()), "nothing of A was written");
    }

    // ---------- tickets ----------

    @Test
    void aPreviewTicketOrCookieOfAOpensNothingOfB() {
        PreviewGrant grantOfA = grant(companyA, "pa" + UUID.randomUUID().toString().replace("-", "").substring(0, 14));
        PreviewGrant grantOfB = grant(companyB, "pb" + UUID.randomUUID().toString().replace("-", "").substring(0, 14));
        open(grantOfA);
        open(grantOfB);
        try {
            assertEquals(Optional.empty(), previewService.exchangeTicket(grantOfB.previewId(),
                    previewAccessStore.issueTicket(grantOfA)), "A's ticket on B's preview origin");
            String cookieOfA = previewService.exchangeTicket(grantOfA.previewId(), previewAccessStore.issueTicket(grantOfA))
                    .orElseThrow();
            assertEquals(PreviewAuthorization.Outcome.ALLOWED,
                    previewService.authorizeOriginRequest(grantOfA.previewId(), List.of(cookieOfA)).outcome());
            assertEquals(PreviewAuthorization.Outcome.NOT_FOUND,
                    previewService.authorizeOriginRequest(grantOfB.previewId(), List.of(cookieOfA)).outcome(),
                    "A's cookie on B's preview origin");
        } finally {
            previewRegistry.remove(grantOfA.previewId());
            previewRegistry.remove(grantOfB.previewId());
        }
    }

    @Test
    void aTerminalTicketCarriesItsOwnCompanyAndWorkspaceOnly() {
        when(workspaceContainerService.ensureTerminalContainerRunning(companyA.owner().getUserAccountId(), companyA.workspaceId()))
                .thenReturn(new RunningWorkspaceContainer(companyA.workspaceId(), "c-" + companyA.tag(),
                        companyA.project().getSharedProjectId()));
        String ticket = companyContext.callAs(companyA.companyId(), () -> terminalSessionTicketService
                .issueTerminalSessionTicket(companyA.owner().getUserAccountId(), companyA.workspaceId()).ticket());
        // B discarding its users' tickets never drops A's.
        assertEquals(0, terminalSessionTicketService.discardTicketsOfUser(companyB.companyId(),
                companyA.owner().getUserAccountId()));
        TerminalTicketGrant grant = terminalSessionTicketService.redeemTerminalSessionTicket(ticket).orElseThrow();
        assertEquals(new TerminalTicketGrant(companyA.companyId(), companyA.owner().getUserAccountId(),
                companyA.workspaceId(), companyA.project().getSharedProjectId()), grant);
        assertTrue(terminalSessionTicketService.redeemTerminalSessionTicket(ticket).isEmpty(), "single use");
        assertNotEquals(companyB.workspaceId(), grant.workspaceId());
    }

    // ---------- helpers ----------

    private void deliver(String eventType, String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        String deliveryId = UUID.randomUUID().toString();
        mockMvc.perform(post("/api/v1/github/webhooks").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header("X-GitHub-Event", eventType).header("X-GitHub-Delivery", deliveryId)
                        .header("X-Hub-Signature-256", signatureOf(body)))
                .andExpect(status().isAccepted());
        for (int attempt = 0; attempt < 200; attempt++) {
            String deliveryStatus = jdbcTemplate.queryForObject("SELECT status FROM github_webhook_deliveries WHERE "
                    + "delivery_id = ?", String.class, deliveryId);
            if (!"RECEIVED".equals(deliveryStatus)) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError(eventType + " delivery was never processed");
    }

    /** GitHub's sha256=HMAC of the raw body with the webhook secret (never printed). */
    private String signatureOf(byte[] body) throws Exception {
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + java.util.HexFormat.of().formatHex(mac.doFinal(body));
    }

    private String projectStatusOf(CompanyWorld world) {
        return jdbcTemplate.queryForObject("SELECT shared_project_status FROM shared_projects WHERE shared_project_id = ?",
                String.class, world.project().getSharedProjectId());
    }

    private static PreviewGrant grant(CompanyWorld world, String previewId) {
        return new PreviewGrant(previewId, world.companyId(), world.owner().getUserAccountId(), world.workspaceId(),
                world.project().getSharedProjectId(), 5173);
    }

    private void open(PreviewGrant grant) {
        previewRegistry.findOrOpen(grant.workspaceId(), grant.port(), 10, () -> new OpenPreview(grant, Instant.now()))
                .orElseThrow();
    }
}
