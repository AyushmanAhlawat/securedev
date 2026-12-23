package com.securedev.backend.githubwebhook;

import com.securedev.backend.company.TestTenants;
import com.securedev.backend.audit.AuditEvent;
import com.securedev.backend.audit.AuditEventRepository;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.git.GitAuthenticationFailedException;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.project.SharedProjectStatus;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The real path: save delivery → commit → AFTER_COMMIT listener → async worker → outcome on the row.
 * Only git (the mirror) and GitHub tokens are mocked; no network.
 */
@SpringBootTest
class GithubWebhookProcessingServiceImplTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(990_000L);
    private static final String FAKE_REPOSITORY_ACCESS_TOKEN = "ghs_fakeTokenForWebhookTest";
    private static final String REPO_OWNER = "g-org";

    @Autowired
    private GithubWebhookDeliveryService githubWebhookDeliveryService;

    @Autowired
    private GithubWebhookDeliveryRepository githubWebhookDeliveryRepository;

    @Autowired
    private SharedProjectRepository sharedProjectRepository;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private AuditEventRepository auditEventRepository;

    @MockitoBean
    private RepositoryMirrorService repositoryMirrorService;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private UserAccount ownerUserAccount;
    private long installationId;
    private String uniqueSuffix;

    @BeforeEach
    void createOwnerAndStubToken() {
        companyId = testTenants.newCompanyId();
        uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = testTenants.owner(companyId, 
                NEXT_GITHUB_USER_ID.incrementAndGet(), "g-owner-" + uniqueSuffix, null);
        installationId = newInstallationId();
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(anyLong(), anyString()))
                .thenReturn(FAKE_REPOSITORY_ACCESS_TOKEN);
    }

    @Test
    void pushRefreshesTheMirrorOfTheMatchingProject() {
        SharedProject sharedProject = createProject("app-" + uniqueSuffix, installationId);
        when(repositoryMirrorService.refreshRepositoryMirror(any(), anyString(), anyString())).thenReturn(true);

        String deliveryId = deliver("push", pushBody(sharedProject.getGithubRepoFullName(), installationId));

        GithubWebhookDelivery githubWebhookDelivery = awaitFinishedDelivery(deliveryId);
        assertEquals(GithubWebhookDeliveryStatus.PROCESSED, githubWebhookDelivery.getStatus());
        assertEquals(sharedProject.getGithubRepoFullName(), githubWebhookDelivery.getRepositoryFullName());
        assertEquals(installationId, githubWebhookDelivery.getInstallationId());
        verify(githubAppInstallationTokenProvider).getRepositoryAccessToken(installationId, sharedProject.getGithubRepoName());
        verify(repositoryMirrorService, times(1)).refreshRepositoryMirror(sharedProject.getSharedProjectId(),
                sharedProject.getGithubRepoFullName(), FAKE_REPOSITORY_ACCESS_TOKEN);

        AuditEvent refreshedAuditEvent = singleAuditEvent(sharedProject, AuditEventType.REPOSITORY_MIRROR_REFRESHED);
        assertNull(refreshedAuditEvent.getActorUserAccountId(), "the system did it");
        assertEquals(sharedProject.getGithubRepoFullName() + " (delivery " + deliveryId + ")",
                refreshedAuditEvent.getAuditTargetDescription());
    }

    @Test
    void pushForAnotherInstallationUnknownRepoOrMissingMirrorIsIgnored() {
        SharedProject sharedProject = createProject("app-" + uniqueSuffix, installationId);

        // Same repo name, different installation: both must match.
        GithubWebhookDelivery otherInstallationDelivery = awaitFinishedDelivery(
                deliver("push", pushBody(sharedProject.getGithubRepoFullName(), newInstallationId())));
        GithubWebhookDelivery unknownRepoDelivery = awaitFinishedDelivery(
                deliver("push", pushBody(REPO_OWNER + "/unknown-" + uniqueSuffix, installationId)));
        assertEquals(GithubWebhookDeliveryStatus.IGNORED, otherInstallationDelivery.getStatus());
        assertEquals(GithubWebhookDeliveryStatus.IGNORED, unknownRepoDelivery.getStatus());
        verify(repositoryMirrorService, never()).refreshRepositoryMirror(any(), anyString(), anyString());

        // Matching project but no mirror on disk yet: nothing to refresh.
        when(repositoryMirrorService.refreshRepositoryMirror(any(), anyString(), anyString())).thenReturn(false);
        GithubWebhookDelivery noMirrorDelivery = awaitFinishedDelivery(
                deliver("push", pushBody(sharedProject.getGithubRepoFullName(), installationId)));
        assertEquals(GithubWebhookDeliveryStatus.IGNORED, noMirrorDelivery.getStatus());
        assertTrue(noMirrorDelivery.getFailureReason().startsWith("no mirror yet"));
        assertTrue(projectAuditEvents(sharedProject).stream().noneMatch(auditEvent ->
                auditEvent.getAuditEventType() == AuditEventType.REPOSITORY_MIRROR_REFRESHED));
    }

    @Test
    void installationDeletedDisablesAllItsProjectsAndLaterPushesAreIgnored() {
        SharedProject firstProject = createProject("one-" + uniqueSuffix, installationId);
        SharedProject secondProject = createProject("two-" + uniqueSuffix, installationId);
        SharedProject otherInstallationProject = createProject("other-" + uniqueSuffix, newInstallationId());

        GithubWebhookDelivery deletedDelivery = awaitFinishedDelivery(
                deliver("installation", installationBody("deleted", installationId)));

        assertEquals(GithubWebhookDeliveryStatus.PROCESSED, deletedDelivery.getStatus());
        assertEquals("deleted", deletedDelivery.getAction());
        assertEquals(SharedProjectStatus.APP_ACCESS_REMOVED, statusOf(firstProject));
        assertEquals(SharedProjectStatus.APP_ACCESS_REMOVED, statusOf(secondProject));
        assertEquals(SharedProjectStatus.ACTIVE, statusOf(otherInstallationProject));
        AuditEvent disabledAuditEvent = singleAuditEvent(firstProject, AuditEventType.PROJECT_DISABLED);
        assertNull(disabledAuditEvent.getActorUserAccountId());
        assertTrue(disabledAuditEvent.getAuditTargetDescription().contains("APP_ACCESS_REMOVED"));

        GithubWebhookDelivery pushAfterRemovalDelivery = awaitFinishedDelivery(
                deliver("push", pushBody(firstProject.getGithubRepoFullName(), installationId)));
        assertEquals(GithubWebhookDeliveryStatus.IGNORED, pushAfterRemovalDelivery.getStatus());
        verify(repositoryMirrorService, never()).refreshRepositoryMirror(any(), anyString(), anyString());
    }

    @Test
    void suspendDisablesAndUnsuspendReenablesOnlySuspendedProjects() {
        SharedProject activeProject = createProject("active-" + uniqueSuffix, installationId);
        SharedProject removedProject = createProject("removed-" + uniqueSuffix, installationId);
        removedProject.setSharedProjectStatus(SharedProjectStatus.APP_ACCESS_REMOVED);
        sharedProjectRepository.save(removedProject);

        awaitFinishedDelivery(deliver("installation", installationBody("suspend", installationId)));
        assertEquals(SharedProjectStatus.APP_SUSPENDED, statusOf(activeProject));
        assertEquals(SharedProjectStatus.APP_ACCESS_REMOVED, statusOf(removedProject), "suspend never hides a removal");

        GithubWebhookDelivery unsuspendDelivery = awaitFinishedDelivery(
                deliver("installation", installationBody("unsuspend", installationId)));
        assertEquals(GithubWebhookDeliveryStatus.PROCESSED, unsuspendDelivery.getStatus());
        assertEquals(SharedProjectStatus.ACTIVE, statusOf(activeProject));
        assertEquals(SharedProjectStatus.APP_ACCESS_REMOVED, statusOf(removedProject), "removed needs a reconnect");
        assertNull(singleAuditEvent(activeProject, AuditEventType.PROJECT_ENABLED).getActorUserAccountId());
        assertTrue(projectAuditEvents(removedProject).stream().noneMatch(auditEvent ->
                auditEvent.getAuditEventType() == AuditEventType.PROJECT_ENABLED));
    }

    @Test
    void repositoriesRemovedDisablesOnlyTheListedReposOfThatInstallation() {
        SharedProject removedProject = createProject("gone-" + uniqueSuffix, installationId);
        SharedProject keptProject = createProject("kept-" + uniqueSuffix, installationId);
        SharedProject otherInstallationProject = createProject("elsewhere-" + uniqueSuffix, newInstallationId());

        String removedRepositoriesBody = """
                {"action":"removed","installation":{"id":%d},
                 "repositories_added":[],
                 "repositories_removed":[{"id":1,"full_name":"%s","private":true},{"id":2,"full_name":"%s"}]}
                """.formatted(installationId, removedProject.getGithubRepoFullName(),
                otherInstallationProject.getGithubRepoFullName());
        GithubWebhookDelivery removedDelivery =
                awaitFinishedDelivery(deliver("installation_repositories", removedRepositoriesBody));

        assertEquals(GithubWebhookDeliveryStatus.PROCESSED, removedDelivery.getStatus());
        assertEquals(removedProject.getGithubRepoFullName(), removedDelivery.getRepositoryFullName());
        assertEquals(SharedProjectStatus.APP_ACCESS_REMOVED, statusOf(removedProject));
        assertEquals(SharedProjectStatus.ACTIVE, statusOf(keptProject));
        assertEquals(SharedProjectStatus.ACTIVE, statusOf(otherInstallationProject), "other installation untouched");

        GithubWebhookDelivery addedDelivery = awaitFinishedDelivery(deliver("installation_repositories",
                "{\"action\":\"added\",\"installation\":{\"id\":" + installationId + "}}"));
        assertEquals(GithubWebhookDeliveryStatus.IGNORED, addedDelivery.getStatus());

        // O4-B1: given back to the App → the removed project is ACTIVE again; others are left as they are.
        String addedRepositoriesBody = """
                {"action":"added","installation":{"id":%d},
                 "repositories_added":[{"id":1,"full_name":"%s"},{"id":3,"full_name":"%s"}],
                 "repositories_removed":[]}
                """.formatted(installationId, removedProject.getGithubRepoFullName(),
                keptProject.getGithubRepoFullName());
        GithubWebhookDelivery reAddedDelivery =
                awaitFinishedDelivery(deliver("installation_repositories", addedRepositoriesBody));
        assertEquals(GithubWebhookDeliveryStatus.PROCESSED, reAddedDelivery.getStatus());
        assertEquals(SharedProjectStatus.ACTIVE, statusOf(removedProject));
        assertEquals(SharedProjectStatus.ACTIVE, statusOf(keptProject));
        assertEquals(removedProject.getGithubRepoFullName() + ": ACTIVE (repository added to App)",
                singleAuditEvent(removedProject, AuditEventType.PROJECT_ENABLED).getAuditTargetDescription());
        assertTrue(projectAuditEvents(keptProject).stream()
                .noneMatch(audit -> audit.getAuditEventType() == AuditEventType.PROJECT_ENABLED));
    }

    @Test
    void unhandledEventsAreIgnoredAndFailuresGetOnlySafeReasons() {
        SharedProject sharedProject = createProject("app-" + uniqueSuffix, installationId);

        assertEquals(GithubWebhookDeliveryStatus.IGNORED,
                awaitFinishedDelivery(deliver("issues", "{\"action\":\"opened\"}")).getStatus());

        GithubWebhookDelivery malformedDelivery = awaitFinishedDelivery(deliver("push", "not json: secret-ish text"));
        assertEquals(GithubWebhookDeliveryStatus.FAILED, malformedDelivery.getStatus());
        assertEquals("could not process the delivery", malformedDelivery.getFailureReason());

        when(repositoryMirrorService.refreshRepositoryMirror(any(), anyString(), anyString()))
                .thenThrow(new GitAuthenticationFailedException());
        GithubWebhookDelivery tokenRejectedDelivery = awaitFinishedDelivery(
                deliver("push", pushBody(sharedProject.getGithubRepoFullName(), installationId)));
        assertEquals(GithubWebhookDeliveryStatus.FAILED, tokenRejectedDelivery.getStatus());
        assertEquals(GitAuthenticationFailedException.SAFE_MESSAGE, tokenRejectedDelivery.getFailureReason());
        assertTrue(tokenRejectedDelivery.getProcessedAt() != null);
    }

    @Test
    void anInstallationNoCompanyLinkedIsRejectedWithASystemAudit() {
        long unknownInstallationId = newInstallationId();
        GithubWebhookDelivery delivery = awaitFinishedDelivery(deliver("installation",
                installationBody("deleted", unknownInstallationId)));

        assertEquals(GithubWebhookDeliveryStatus.IGNORED, delivery.getStatus());
        assertEquals("installation not linked to any company", delivery.getFailureReason());
        List<AuditEvent> systemAudits = testTenants.allRows(AuditEvent.class).stream()
                .filter(auditEvent -> auditEvent.getAuditEventType() == AuditEventType.GITHUB_WEBHOOK_UNKNOWN_INSTALLATION
                        && ("installation #" + unknownInstallationId + ", installation")
                        .equals(auditEvent.getAuditTargetDescription()))
                .toList();
        assertEquals(1, systemAudits.size());
        assertNull(systemAudits.getFirst().getActorUserAccountId());
    }

    @Test
    void theInstallationNamesItsCompanyAndOtherCompaniesProjectsAreNeverTouched() {
        SharedProject ownProject = createProject("own-" + uniqueSuffix, installationId);
        Long otherCompanyId = testTenants.newCompanyId();
        UserAccount otherOwner = testTenants.owner(otherCompanyId, NEXT_GITHUB_USER_ID.incrementAndGet(),
                "g-other-" + uniqueSuffix, null);
        SharedProject foreignProject = new SharedProject(REPO_OWNER, "foreign-" + uniqueSuffix, "main", otherOwner);
        foreignProject.setGithubAppInstallationId(installationId); // same id, but the installation is not theirs
        foreignProject = sharedProjectRepository.save(foreignProject);

        awaitFinishedDelivery(deliver("installation", installationBody("suspend", installationId)));

        assertEquals(SharedProjectStatus.APP_SUSPENDED, statusOf(ownProject));
        assertEquals(SharedProjectStatus.ACTIVE, sharedProjectRepository.findByCompanyIdAndSharedProjectId(otherCompanyId,
                foreignProject.getSharedProjectId()).orElseThrow().getSharedProjectStatus());
    }

    // ---------- helpers ----------

    private SharedProject createProject(String githubRepoName, long githubAppInstallationId) {
        SharedProject sharedProject = new SharedProject(REPO_OWNER, githubRepoName, "main", ownerUserAccount);
        sharedProject.setGithubAppInstallationId(githubAppInstallationId);
        testTenants.linkGithubInstallation(companyId, githubAppInstallationId);
        return sharedProjectRepository.save(sharedProject);
    }

    /** Saves the delivery like the controller does; the worker picks it up after the commit. */
    private String deliver(String eventType, String jsonBody) {
        String deliveryId = UUID.randomUUID().toString();
        assertTrue(githubWebhookDeliveryService.recordDelivery(deliveryId, eventType,
                jsonBody.getBytes(StandardCharsets.UTF_8)));
        return deliveryId;
    }

    private GithubWebhookDelivery awaitFinishedDelivery(String deliveryId) {
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < deadlineNanos) {
            GithubWebhookDelivery githubWebhookDelivery =
                    githubWebhookDeliveryRepository.findByDeliveryId(deliveryId).orElseThrow();
            if (githubWebhookDelivery.getStatus() != GithubWebhookDeliveryStatus.RECEIVED) {
                return githubWebhookDelivery;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException interruptedException) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return fail("webhook delivery was not processed in time");
    }

    private SharedProjectStatus statusOf(SharedProject sharedProject) {
        return sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProject.getSharedProjectId()).orElseThrow().getSharedProjectStatus();
    }

    private List<AuditEvent> projectAuditEvents(SharedProject sharedProject) {
        return auditEventRepository.findByCompanyIdAndSharedProjectIdOrderByOccurredAtDesc(companyId,
                        
                sharedProject.getSharedProjectId(), PageRequest.of(0, 50));
    }

    private AuditEvent singleAuditEvent(SharedProject sharedProject, AuditEventType auditEventType) {
        List<AuditEvent> matchingAuditEvents = projectAuditEvents(sharedProject).stream()
                .filter(auditEvent -> auditEvent.getAuditEventType() == auditEventType)
                .toList();
        assertEquals(1, matchingAuditEvents.size(), "expected one " + auditEventType);
        return matchingAuditEvents.getFirst();
    }

    private static String pushBody(String githubRepoFullName, long githubAppInstallationId) {
        return """
                {"ref":"refs/heads/main","before":"0000","after":"1111",
                 "repository":{"id":7,"full_name":"%s","private":true,"owner":{"login":"g-org"}},
                 "installation":{"id":%d,"node_id":"x"},
                 "commits":[{"id":"1111","message":"do not store me"}]}
                """.formatted(githubRepoFullName, githubAppInstallationId);
    }

    private static String installationBody(String action, long githubAppInstallationId) {
        return "{\"action\":\"" + action + "\",\"installation\":{\"id\":" + githubAppInstallationId
                + ",\"account\":{\"login\":\"g-org\"}}}";
    }

    private static long newInstallationId() {
        return ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE);
    }
}
