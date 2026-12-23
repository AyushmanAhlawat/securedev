package com.securedev.backend.notification;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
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
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature K (K8): owner-only plain-text announcements that show up in every member's feed as ANNOUNCEMENT.
 * NOT @Transactional (real per-request transactions).
 */
@SpringBootTest
@AutoConfigureMockMvc
class ProjectAnnouncementApiTest {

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
    private AuditService auditService;

    @Autowired
    private ProjectNotificationRepository projectNotificationRepository;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private GithubAppClient githubAppClient;

    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private UserAccount ownerUserAccount;
    private UserAccount memberUserAccount;
    private UserAccount strangerUserAccount;
    private Long sharedProjectId;

    @BeforeEach
    void ownerAndMemberInAProject() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = registerOwner("pa-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("pa-member-" + uniqueSuffix);
        strangerUserAccount = registerUser("pa-stranger-" + uniqueSuffix);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString())).thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");

        signInAs(ownerUserAccount);
        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"pa-org\",\"githubRepoName\":\"pa-repo-" + uniqueSuffix + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubLogin\":\"" + memberUserAccount.getGithubLogin() + "\",\"sharedFolderPath\":\"src\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void ownerPostsMembersSeeItInTheirFeedAndTheListAndTheAuditHasTheIdOnly() throws Exception {
        String postedJson = postAnnouncement("{\"title\":\"Freeze on Friday\",\"body\":\"No merges after 5pm.\\nThanks!\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Freeze on Friday"))
                .andExpect(jsonPath("$.body").value("No merges after 5pm.\nThanks!"))
                .andReturn().getResponse().getContentAsString();
        Long announcementId = ((Number) JsonPath.read(postedJson, "$.announcementId")).longValue();

        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/me/notifications"))
                .andExpect(jsonPath("$.items[0].id").value(announcementId))
                .andExpect(jsonPath("$.items[0].type").value("ANNOUNCEMENT"))
                .andExpect(jsonPath("$.items[0].title").value("Freeze on Friday"))
                .andExpect(jsonPath("$.items[0].body").value("No merges after 5pm.\nThanks!"))
                .andExpect(jsonPath("$.items[0].read").value(false));
        mockMvc.perform(get("/api/v1/me/notifications/unread-count")).andExpect(jsonPath("$.unreadCount").value(1));
        mockMvc.perform(get("/api/v1/projects/{id}/announcements", sharedProjectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].announcementId").value(announcementId));

        assertEquals(List.of("announcement #" + announcementId), auditTargetsOf("ANNOUNCEMENT_POSTED"));
    }

    @Test
    void theAuthorsOwnAnnouncementIsReadForThemWithoutMarkingOlderItemsRead() throws Exception {
        projectNotificationRepository.save(ProjectNotification.defaultBranchUpdated(companyId, sharedProjectId,
                "main was updated: 1 new commit", "c".repeat(40), 1, 1));
        String postedJson = postAnnouncement("{\"title\":\"t\",\"body\":\"b\"}").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long announcementId = ((Number) JsonPath.read(postedJson, "$.announcementId")).longValue();

        mockMvc.perform(get("/api/v1/me/notifications"))
                .andExpect(jsonPath("$.items[0].id").value(announcementId))
                .andExpect(jsonPath("$.items[0].read").value(true))
                .andExpect(jsonPath("$.items[1].type").value("MAIN_UPDATED"))
                .andExpect(jsonPath("$.items[1].read").value(false));
        mockMvc.perform(get("/api/v1/me/notifications/unread-count")).andExpect(jsonPath("$.unreadCount").value(1));

        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/me/notifications/unread-count")).andExpect(jsonPath("$.unreadCount").value(2));
        mockMvc.perform(get("/api/v1/me/notifications")).andExpect(jsonPath("$.items[0].read").value(false));
    }

    @Test
    void onlyTheOwnerMayPostOrDeleteAndStrangersSeeNothing() throws Exception {
        String postedJson = postAnnouncement("{\"title\":\"t\",\"body\":\"b\"}").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long announcementId = ((Number) JsonPath.read(postedJson, "$.announcementId")).longValue();

        signInAs(memberUserAccount);
        postAnnouncement("{\"title\":\"t\",\"body\":\"b\"}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Your role does not allow you to post announcements"));
        mockMvc.perform(delete("/api/v1/projects/{id}/announcements/{aid}", sharedProjectId, announcementId))
                .andExpect(status().isForbidden());

        signInAs(strangerUserAccount);
        postAnnouncement("{\"title\":\"t\",\"body\":\"b\"}").andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/projects/{id}/announcements", sharedProjectId)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/me/notifications")).andExpect(jsonPath("$.items.length()").value(0));

        signInAs(ownerUserAccount);
        mockMvc.perform(delete("/api/v1/projects/{id}/announcements/{aid}", sharedProjectId, announcementId))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete("/api/v1/projects/{id}/announcements/{aid}", sharedProjectId, announcementId))
                .andExpect(status().isNotFound());
        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/me/notifications")).andExpect(jsonPath("$.items.length()").value(0));
        assertEquals(List.of("announcement #" + announcementId), auditTargetsOf("ANNOUNCEMENT_DELETED"));
    }

    @Test
    void titleAndBodyLimitsPlainTextAndUnknownFieldsAreEnforced() throws Exception {
        String title120 = "t".repeat(120);
        String body2000 = "b".repeat(2000);
        postAnnouncement("{\"title\":\"" + title120 + "\",\"body\":\"" + body2000 + "\"}").andExpect(status().isCreated());

        postAnnouncement("{\"title\":\"" + title120 + "t\",\"body\":\"b\"}").andExpect(status().isBadRequest());
        postAnnouncement("{\"title\":\"t\",\"body\":\"" + body2000 + "b\"}").andExpect(status().isBadRequest());
        postAnnouncement("{\"title\":\"\",\"body\":\"b\"}").andExpect(status().isBadRequest());
        postAnnouncement("{\"title\":\"   \",\"body\":\"b\"}").andExpect(status().isBadRequest());
        postAnnouncement("{\"title\":\"t\"}").andExpect(status().isBadRequest());
        postAnnouncement("{\"title\":\"t\\u0007\",\"body\":\"b\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Announcements must be plain text"));
        postAnnouncement("{\"title\":\"t\",\"body\":\"b\\u202Eevil\"}").andExpect(status().isBadRequest());
        postAnnouncement("{\"title\":\"t\",\"body\":\"b\",\"html\":\"<b>x</b>\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for field(s): unknownFields"));

        mockMvc.perform(get("/api/v1/projects/{id}/announcements", sharedProjectId))
                .andExpect(jsonPath("$.length()").value(1));
    }

    private ResultActions postAnnouncement(String requestJson) throws Exception {
        return mockMvc.perform(post("/api/v1/projects/{id}/announcements", sharedProjectId)
                .contentType(MediaType.APPLICATION_JSON).content(requestJson));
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
