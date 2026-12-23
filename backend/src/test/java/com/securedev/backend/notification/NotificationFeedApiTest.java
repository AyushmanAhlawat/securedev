package com.securedev.backend.notification;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.git.GitChangedPathNames;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.githubwebhook.DefaultBranchUpdatedEvent;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature K (K4–K6): one MAIN_UPDATED per (project, commit), and a per-user feed with counts only — total and
 * "in your folder" — scoped to the caller's projects. NOT @Transactional: the notifier runs after commit.
 */
@SpringBootTest
@AutoConfigureMockMvc
class NotificationFeedApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;
    @Autowired
    private com.securedev.backend.company.CompanyContext companyContext;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(999_800L);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private DefaultBranchUpdateNotifier defaultBranchUpdateNotifier;

    @Autowired
    private ProjectNotificationRepository projectNotificationRepository;

    @Autowired
    private ApplicationEventPublisher applicationEventPublisher;

    @Autowired
    private PlatformTransactionManager platformTransactionManager;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    @MockitoBean
    private RepositoryMirrorService repositoryMirrorService;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    private UserAccount ownerUserAccount;
    private UserAccount memberUserAccount;
    private UserAccount strangerUserAccount;
    private Long sharedProjectId;
    private Long otherSharedProjectId;

    @BeforeEach
    void ownerAndFolderMemberInAProject() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = registerOwner("nf-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("nf-member-" + uniqueSuffix);
        strangerUserAccount = registerUser("nf-stranger-" + uniqueSuffix);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString())).thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
        when(repositoryMirrorService.countCommitsBetween(anyLong(), anyString(), anyString())).thenReturn(3);
        when(repositoryMirrorService.listChangedPathsBetween(anyLong(), anyString(), anyString())).thenReturn(
                new GitChangedPathNames(List.of("src/a.ts", "src/deep/b.ts", "docs/secret-plan.md", "srcOld/c.ts"), false));

        signInAs(ownerUserAccount);
        sharedProjectId = connectProject("nf-repo-" + uniqueSuffix);
        otherSharedProjectId = connectProject("nf-other-" + uniqueSuffix);
        mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubLogin\":\"" + memberUserAccount.getGithubLogin() + "\",\"sharedFolderPath\":\"src\"}"))
                .andExpect(status().isCreated());
    }

    private Long connectProject(String githubRepoName) throws Exception {
        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"nf-org\",\"githubRepoName\":\"" + githubRepoName + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
    }

    private static DefaultBranchUpdatedEvent pushTo(Long projectId, char afterDigit, String deliveryId) {
        return new DefaultBranchUpdatedEvent(projectId, "a".repeat(40), String.valueOf(afterDigit).repeat(40), deliveryId, "main");
    }

    @Test
    void onePushIsOneNotificationAndARedeliveryOrConcurrentDuplicateCreatesNone() throws Exception {
        assertTrue(notifyInCompany(pushTo(sharedProjectId, 'b', "delivery-1")));
        assertFalse(notifyInCompany(pushTo(sharedProjectId, 'b', "delivery-1")));
        assertFalse(notifyInCompany(pushTo(sharedProjectId, 'b', "delivery-2")));

        Callable<Boolean> sameCommitAgain = () -> notifyInCompany(
                pushTo(sharedProjectId, 'c', UUID.randomUUID().toString()));
        try (ExecutorService callers = Executors.newFixedThreadPool(4)) {
            long createdCount = callers.invokeAll(List.of(sameCommitAgain, sameCommitAgain, sameCommitAgain, sameCommitAgain))
                    .stream().filter(result -> {
                        try {
                            return result.get();
                        } catch (Exception failure) {
                            throw new IllegalStateException(failure);
                        }
                    }).count();
            assertEquals(1, createdCount, "unique per (project, commit)");
        }
        assertEquals(2, feedOf(ownerUserAccount).size());
        // Home alerts: one DEFAULT_BRANCH_UPDATED per new commit for each project member, none for a stranger.
        for (UserAccount member : List.of(ownerUserAccount, memberUserAccount)) {
            assertEquals(2, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_alerts WHERE recipient_user_account_id = ? "
                    + "AND alert_type = 'DEFAULT_BRANCH_UPDATED'", Integer.class, member.getUserAccountId()));
        }
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_alerts WHERE recipient_user_account_id = ?",
                Integer.class, strangerUserAccount.getUserAccountId()));
    }

    @Test
    void theAfterCommitListenerCreatesTheNotificationInTheBackground() throws Exception {
        new TransactionTemplate(platformTransactionManager).executeWithoutResult(transactionStatus ->
                applicationEventPublisher.publishEvent(pushTo(sharedProjectId, 'd', "delivery-async")));

        for (int attempt = 0; attempt < 100 && !projectNotificationRepository
                .existsByCompanyIdAndSharedProjectIdAndNotificationTypeAndNewCommitId(companyId, sharedProjectId,
                        ProjectNotificationType.MAIN_UPDATED, "d".repeat(40)); attempt++) {
            Thread.sleep(50);
        }
        assertEquals(1, feedOf(ownerUserAccount).size());
    }

    @Test
    void feedShowsCountsPerCallerAndNeverFileNames() throws Exception {
        notifyInCompany(pushTo(sharedProjectId, 'e', "delivery-e"));

        signInAs(memberUserAccount);
        String memberFeedJson = mockMvc.perform(get("/api/v1/me/notifications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].type").value("MAIN_UPDATED"))
                .andExpect(jsonPath("$.items[0].title").value("main was updated: 3 new commits"))
                .andExpect(jsonPath("$.items[0].commitCount").value(3))
                .andExpect(jsonPath("$.items[0].totalChangedFiles").value(4))
                .andExpect(jsonPath("$.items[0].changedFilesInYourFolder").value(2))
                .andExpect(jsonPath("$.items[0].read").value(false))
                .andReturn().getResponse().getContentAsString();
        for (String fileName : List.of("a.ts", "b.ts", "secret-plan", "srcOld", "docs")) {
            assertFalse(memberFeedJson.contains(fileName), "no file names in the feed");
        }

        signInAs(ownerUserAccount);
        mockMvc.perform(get("/api/v1/me/notifications"))
                .andExpect(jsonPath("$.items[0].changedFilesInYourFolder").value(4));

        signInAs(strangerUserAccount);
        mockMvc.perform(get("/api/v1/me/notifications")).andExpect(jsonPath("$.items.length()").value(0));
        mockMvc.perform(get("/api/v1/me/notifications/unread-count")).andExpect(jsonPath("$.unreadCount").value(0));
    }

    @Test
    void feedIsScopedToTheCallersProjectsAndUnreadCountsAndMarkReadWork() throws Exception {
        notifyInCompany(pushTo(sharedProjectId, 'f', "delivery-f"));
        notifyInCompany(pushTo(otherSharedProjectId, 'f', "delivery-g"));

        signInAs(memberUserAccount);
        assertEquals(List.of(sharedProjectId), feedOf(memberUserAccount).stream()
                .map(item -> ((Number) item).longValue()).toList(), "only the member's project");
        mockMvc.perform(get("/api/v1/me/notifications/unread-count")).andExpect(jsonPath("$.unreadCount").value(1));
        Long newestId = newestNotificationIdOf(memberUserAccount);
        mockMvc.perform(post("/api/v1/me/notifications/read").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"upToId\":" + newestId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(0));
        mockMvc.perform(get("/api/v1/me/notifications")).andExpect(jsonPath("$.items[0].read").value(true));
        // Markers never move back.
        mockMvc.perform(post("/api/v1/me/notifications/read").contentType(MediaType.APPLICATION_JSON).content("{\"upToId\":1}"))
                .andExpect(jsonPath("$.unreadCount").value(0));

        signInAs(ownerUserAccount);
        mockMvc.perform(get("/api/v1/me/notifications/unread-count")).andExpect(jsonPath("$.unreadCount").value(2));
    }

    @Test
    void pagingValidationAndSignInAreEnforced() throws Exception {
        notifyInCompany(pushTo(sharedProjectId, '1', "p1"));
        notifyInCompany(pushTo(sharedProjectId, '2', "p2"));
        notifyInCompany(pushTo(sharedProjectId, '3', "p3"));
        signInAs(ownerUserAccount);

        String firstPage = mockMvc.perform(get("/api/v1/me/notifications").param("limit", "2"))
                .andExpect(jsonPath("$.items.length()").value(2)).andReturn().getResponse().getContentAsString();
        Number nextBeforeId = JsonPath.read(firstPage, "$.nextBeforeId");
        mockMvc.perform(get("/api/v1/me/notifications").param("limit", "2").param("beforeId", nextBeforeId.toString()))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.nextBeforeId").doesNotExist());

        mockMvc.perform(get("/api/v1/me/notifications").param("limit", "51")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/me/notifications").param("limit", "0")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/me/notifications").param("beforeId", "-5")).andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/me/notifications/read").contentType(MediaType.APPLICATION_JSON)
                .content("{\"upToId\":5,\"extra\":true}")).andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/me/notifications/read").contentType(MediaType.APPLICATION_JSON)
                .content("{\"upToId\":0}")).andExpect(status().isBadRequest());

        when(currentUserProvider.getCurrentUserAccountId())
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in with GitHub"));
        mockMvc.perform(get("/api/v1/me/notifications")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/me/notifications/unread-count")).andExpect(status().isUnauthorized());
    }

    @Test
    void likeWildcardsInFolderNamesAreEscaped() {
        assertEquals("a!_b!%c!!d", UserNotificationFeedServiceImpl.escapeLikePattern("a_b%c!d"));
        assertEquals("main was updated: 1 new commit", DefaultBranchUpdateNotifierImpl.titleOf("main", 1));
        assertEquals("main was updated", DefaultBranchUpdateNotifierImpl.titleOf("main", null));
    }

    @Test
    void gitFailureStillNotifiesWithUnknownCounts() throws Exception {
        when(repositoryMirrorService.countCommitsBetween(eq(sharedProjectId), anyString(), eq("9".repeat(40))))
                .thenThrow(new IllegalStateException("git rev-list failed"));

        assertTrue(notifyInCompany(pushTo(sharedProjectId, '9', "delivery-9")));

        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/me/notifications"))
                .andExpect(jsonPath("$.items[0].title").value("main was updated"))
                .andExpect(jsonPath("$.items[0].commitCount").doesNotExist())
                .andExpect(jsonPath("$.items[0].changedFilesInYourFolder").doesNotExist());
    }

    /** Project ids of the caller's feed items. */
    private List<Object> feedOf(UserAccount userAccount) throws Exception {
        signInAs(userAccount);
        String feedJson = mockMvc.perform(get("/api/v1/me/notifications")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(feedJson, "$.items[*].sharedProjectId");
    }

    private Long newestNotificationIdOf(UserAccount userAccount) throws Exception {
        signInAs(userAccount);
        String feedJson = mockMvc.perform(get("/api/v1/me/notifications")).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(feedJson, "$.items[0].id")).longValue();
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

    /** Like the webhook worker: the notifier runs in the project's company. */
    private boolean notifyInCompany(DefaultBranchUpdatedEvent defaultBranchUpdatedEvent) {
        return companyContext.callAs(companyId,
                () -> defaultBranchUpdateNotifier.notifyDefaultBranchUpdated(defaultBranchUpdatedEvent));
    }
}
