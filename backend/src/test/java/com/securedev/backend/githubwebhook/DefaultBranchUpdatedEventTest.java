package com.securedev.backend.githubwebhook;

import com.securedev.backend.company.TestTenants;
import com.securedev.backend.audit.AuditEvent;
import com.securedev.backend.audit.AuditEventRepository;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Feature K (K1 + B): a default-branch push publishes ONE DefaultBranchUpdatedEvent per delivery, after commit
 * and only once the mirror has the new commit; other refs and deletions publish nothing; GitHub's default branch
 * is adopted from push payloads.
 */
@SpringBootTest
@Import(DefaultBranchUpdatedEventTest.EventCollectorConfiguration.class)
class DefaultBranchUpdatedEventTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(999_000L);
    private static final String REPO_OWNER = "k-org";

    /** Collects events the way the notifier will receive them: after the publishing transaction commits. */
    @TestConfiguration
    static class EventCollectorConfiguration {

        @Bean
        CollectedEvents collectedEvents() {
            return new CollectedEvents();
        }
    }

    static class CollectedEvents {

        final List<DefaultBranchUpdatedEvent> events = new CopyOnWriteArrayList<>();

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        void onDefaultBranchUpdated(DefaultBranchUpdatedEvent defaultBranchUpdatedEvent) {
            events.add(defaultBranchUpdatedEvent);
        }

        List<DefaultBranchUpdatedEvent> ofProject(Long sharedProjectId) {
            return events.stream().filter(event -> event.sharedProjectId().equals(sharedProjectId)).toList();
        }
    }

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

    @Autowired
    private CollectedEvents collectedEvents;

    @MockitoBean
    private RepositoryMirrorService repositoryMirrorService;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    /** Commits the (fake) mirror contains. */
    private final Set<String> commitsInMirror = ConcurrentHashMap.newKeySet();
    private SharedProject sharedProject;
    private long installationId;

    @BeforeEach
    void projectWithAMirror() {
        companyId = testTenants.newCompanyId();
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        UserAccount ownerUserAccount = testTenants.owner(companyId, 
                NEXT_GITHUB_USER_ID.incrementAndGet(), "k-owner-" + uniqueSuffix, null);
        installationId = ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE);
        SharedProject newProject = new SharedProject(REPO_OWNER, "k-app-" + uniqueSuffix, "main", ownerUserAccount);
        newProject.setGithubAppInstallationId(installationId);
        testTenants.linkGithubInstallation(companyId, installationId);
        sharedProject = sharedProjectRepository.save(newProject);
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(anyLong(), anyString())).thenReturn("test-token");
        when(repositoryMirrorService.refreshRepositoryMirror(any(), anyString(), anyString())).thenReturn(true);
        when(repositoryMirrorService.containsCommit(eq(sharedProject.getSharedProjectId()), anyString()))
                .thenAnswer(invocation -> commitsInMirror.contains(invocation.<String>getArgument(1)));
    }

    @Test
    void defaultBranchPushPublishesOneEventAfterCommitOnceTheMirrorHasTheCommit() {
        String beforeCommitId = commitId('a');
        String afterCommitId = commitId('b');
        commitsInMirror.add(afterCommitId);

        String deliveryId = deliverAndAwait(pushBody("refs/heads/main", beforeCommitId, afterCommitId, "main"));

        assertEquals(List.of(new DefaultBranchUpdatedEvent(sharedProject.getSharedProjectId(), beforeCommitId,
                afterCommitId, deliveryId, "main")), collectedEvents.ofProject(sharedProject.getSharedProjectId()));
    }

    @Test
    void otherBranchesDeletionsAndMalformedIdsPublishNothing() {
        commitsInMirror.add(commitId('c'));
        deliverAndAwait(pushBody("refs/heads/feature-x", commitId('a'), commitId('c'), "main"));
        deliverAndAwait(pushBody("refs/heads/main", commitId('c'), "0".repeat(40), "main")); // deleted
        deliverAndAwait(pushBody("refs/heads/main", "0000", "1111", "main"));                 // malformed
        deliverAndAwait(pushBody("refs/tags/v1", commitId('a'), commitId('c'), "main"));

        assertTrue(collectedEvents.ofProject(sharedProject.getSharedProjectId()).isEmpty());
    }

    @Test
    void anUpdateWhoseCommitArrivesLaterIsPublishedByALaterRefresh() {
        String firstAfter = commitId('d');
        String firstDelivery = deliverAndAwait(pushBody("refs/heads/main", commitId('a'), firstAfter, "main"));
        assertTrue(collectedEvents.ofProject(sharedProject.getSharedProjectId()).isEmpty(), "commit not in the mirror yet");

        // Another delivery's refresh (even for another branch) brings the commit in: the waiting update goes out.
        commitsInMirror.add(firstAfter);
        deliverAndAwait(pushBody("refs/heads/feature-y", commitId('a'), commitId('e'), "main"));

        List<DefaultBranchUpdatedEvent> publishedEvents = collectedEvents.ofProject(sharedProject.getSharedProjectId());
        assertEquals(1, publishedEvents.size());
        assertEquals(firstDelivery, publishedEvents.getFirst().deliveryId());
        assertEquals(firstAfter, publishedEvents.getFirst().afterSha());
    }

    @Test
    void noMirrorYetPublishesNothing() {
        when(repositoryMirrorService.refreshRepositoryMirror(any(), anyString(), anyString())).thenReturn(false);
        commitsInMirror.add(commitId('f'));

        deliverAndAwait(pushBody("refs/heads/main", commitId('a'), commitId('f'), "main"));

        assertTrue(collectedEvents.ofProject(sharedProject.getSharedProjectId()).isEmpty());
    }

    @Test
    void githubsDefaultBranchFromThePushIsAdoptedAndAudited() {
        commitsInMirror.add(commitId('9'));

        deliverAndAwait(pushBody("refs/heads/trunk", commitId('8'), commitId('9'), "trunk"));

        assertEquals("trunk", sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProject.getSharedProjectId())
                .orElseThrow().getDefaultBranchName());
        List<AuditEvent> branchChanges = auditEventRepository.findByCompanyIdAndSharedProjectIdOrderByOccurredAtDesc(companyId,
                        
                        sharedProject.getSharedProjectId(), PageRequest.of(0, 20)).stream()
                .filter(auditEvent -> auditEvent.getAuditEventType() == AuditEventType.PROJECT_DEFAULT_BRANCH_CHANGED)
                .toList();
        assertEquals(1, branchChanges.size());
        assertEquals(sharedProject.getGithubRepoFullName() + ": main -> trunk",
                branchChanges.getFirst().getAuditTargetDescription());
        assertEquals(1, collectedEvents.ofProject(sharedProject.getSharedProjectId()).size(),
                "the push to the new default branch counts");

        // An invalid name from a payload is ignored.
        deliverAndAwait(pushBody("refs/heads/x", commitId('8'), commitId('9'), "../evil"));
        assertEquals("trunk", sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProject.getSharedProjectId())
                .orElseThrow().getDefaultBranchName());
    }

    private String deliverAndAwait(String jsonBody) {
        String deliveryId = UUID.randomUUID().toString();
        assertTrue(githubWebhookDeliveryService.recordDelivery(deliveryId, "push", jsonBody.getBytes(StandardCharsets.UTF_8)));
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < deadlineNanos) {
            if (githubWebhookDeliveryRepository.findByDeliveryId(deliveryId).orElseThrow().getStatus()
                    != GithubWebhookDeliveryStatus.RECEIVED) {
                sleepBriefly(); // after-commit listeners run right after the worker's transaction
                return deliveryId;
            }
            sleepBriefly();
        }
        return fail("webhook delivery was not processed in time");
    }

    private String pushBody(String ref, String beforeCommitId, String afterCommitId, String githubDefaultBranch) {
        return """
                {"ref":"%s","before":"%s","after":"%s",
                 "repository":{"full_name":"%s","default_branch":"%s"},
                 "installation":{"id":%d}}
                """.formatted(ref, beforeCommitId, afterCommitId, sharedProject.getGithubRepoFullName(),
                githubDefaultBranch, installationId);
    }

    private static String commitId(char hexDigit) {
        return String.valueOf(hexDigit).repeat(40);
    }

    private static void sleepBriefly() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException interruptedException) {
            Thread.currentThread().interrupt();
        }
    }
}
