package com.securedev.backend.invite;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditEvent;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.auth.SignInMethod;
import com.securedev.backend.auth.TestAuthenticator;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.company.TestTenants;
import com.securedev.backend.email.TestEmailSender;
import com.securedev.backend.project.ProjectMember;
import com.securedev.backend.project.ProjectMemberRepository;
import com.securedev.backend.project.ProjectMemberRole;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.UserAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature O3: invites by email with a role and project access; accepting sets name + password + authenticator; the
 * link works once, for 7 days; resend replaces it, revoke stops it. Mail is captured (TestEmailSender).
 */
@SpringBootTest
@AutoConfigureMockMvc
class InviteApiTest {

    private static final Pattern INVITE_TOKEN = Pattern.compile("invite/accept\\?token=([A-Za-z0-9_%-]+)");
    private static final String PASSWORD = "a long and unusual passphrase";

    @Autowired private MockMvc mockMvc;
    @Autowired private TestTenants testTenants;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserSessionService userSessionService;
    @Autowired private TestEmailSender testEmailSender;
    @Autowired private SharedProjectRepository sharedProjectRepository;
    @Autowired private ProjectMemberRepository projectMemberRepository;

    private Long companyId;
    private UserAccount owner;
    private SharedProject payflow;
    private SharedProject other;
    private String suffix;

    @BeforeEach
    void onboardedCompany() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        companyId = testTenants.newCompanyId();
        owner = testTenants.owner(companyId, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE),
                "inv-owner-" + suffix, "Olive Owner");
        payflow = projectOwnedByOwner("payflow");
        other = projectOwnedByOwner("other");
        testTenants.linkGithubInstallation(companyId, ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE));
    }

    @Test
    void aDeveloperIsInvitedWithFolderAccessAcceptsSetsUpTheAuthenticatorAndSeesOnlyThatProject() throws Exception {
        String email = "dev-" + suffix + "@example.com";
        String body = invite(sessionOf(owner), email, "DEVELOPER",
                "[{\"projectId\":" + payflow.getSharedProjectId() + ",\"access\":\"FOLDER\",\"folder\":\"/src/\"}]")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.roleName").value("Developer"))
                .andExpect(jsonPath("$.projects[0].folder").value("src"))
                .andExpect(jsonPath("$.projects[0].projectName").value(payflow.getGithubRepoFullName()))
                .andReturn().getResponse().getContentAsString();
        String token = tokenSentTo(email);
        assertFalse(body.contains(token), "the token is only in the email");
        assertNotEquals(token, jdbcTemplate.queryForObject("SELECT token_hash FROM invites WHERE email = ?",
                String.class, email));

        Browser invitee = new Browser();
        invitee.postJson("/api/v1/invites/lookup", "{\"token\":\"" + token + "\"}", 200);
        Map<String, Object> lookup = JsonPath.read(invitee.last, "$");
        assertEquals(Map.of("companyName", lookup.get("companyName"), "companySlug", lookup.get("companySlug"),
                "invitedByName", "Olive Owner", "roleName", "Developer", "email", email, "forExistingAccount", false),
                lookup); // nothing else about the company

        invitee.postJson("/api/v1/invites/accept", acceptBody(token, "Dana Developer"), 200);
        invitee.send(get("/api/v1/projects"), 401); // not signed in until the authenticator is set up
        String recoveryCodes = setUpAuthenticator(invitee);
        assertTrue(recoveryCodes.contains("recoveryCodes"));

        invitee.send(get("/api/v1/me"), 200);
        assertEquals("DEVELOPER", JsonPath.read(invitee.last, "$.role"));
        assertEquals("DONE", JsonPath.read(invitee.last, "$.onboarding.nextStep"));
        invitee.send(get("/api/v1/projects"), 200);
        assertEquals(List.of(payflow.getSharedProjectId().intValue()), JsonPath.read(invitee.last, "$[*].sharedProjectId"));
        assertEquals(List.of("src"), JsonPath.read(invitee.last, "$[*].mySharedFolderPath"));

        invitee.postJson("/api/v1/invites/lookup", "{\"token\":\"" + token + "\"}", 410); // used once
        assertEquals("This invite was already used. Sign in instead.", JsonPath.read(invitee.last, "$.message"));
        assertEquals(1, targetsOf(AuditEventType.INVITE_CREATED).size());
        assertEquals(1, targetsOf(AuditEventType.INVITE_ACCEPTED).size());
    }

    @Test
    void theInviteRulesNoEscalationNoDuplicatesAndProjectAccessOnlyWhereTheInviterManagesIt() throws Exception {
        MockHttpSession ownerSession = sessionOf(owner);
        invite(ownerSession, "not-an-email", "DEVELOPER", "[]").andExpect(status().isBadRequest());
        invite(ownerSession, "x-" + suffix + "@example.com", "WIZARD", "[]").andExpect(status().isBadRequest());
        invite(ownerSession, "x-" + suffix + "@example.com", "DEVELOPER",
                "[{\"projectId\":" + payflow.getSharedProjectId() + ",\"access\":\"FOLDER\"}]")
                .andExpect(status().isBadRequest()); // FOLDER without a folder
        invite(ownerSession, "dup-" + suffix + "@example.com", "VIEWER", "[]").andExpect(status().isCreated());
        invite(ownerSession, "DUP-" + suffix + "@example.com", "VIEWER", "[]").andExpect(status().isConflict());
        jdbcTemplate.update("UPDATE user_accounts SET email = ? WHERE user_account_id = ?",
                "olive-" + suffix + "@example.com", owner.getUserAccountId());
        invite(ownerSession, "olive-" + suffix + "@example.com", "VIEWER", "[]").andExpect(status().isConflict());

        // A custom role that may invite and manage payflow's access, nothing else.
        jdbcTemplate.update("INSERT INTO company_roles (company_id, role_name, created_at, updated_at) "
                + "VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", companyId, "Recruiter " + suffix);
        Long recruiterRole = jdbcTemplate.queryForObject("SELECT company_role_id FROM company_roles WHERE role_name = ?",
                Long.class, "Recruiter " + suffix);
        for (String permission : List.of("members.invite", "project.members.manage", "project.code.write")) {
            jdbcTemplate.update("INSERT INTO company_role_permissions (company_role_id, permission_key) VALUES (?, ?)",
                    recruiterRole, permission);
        }
        UserAccount recruiter = testTenants.user(companyId, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE),
                "recruiter-" + suffix, null);
        jdbcTemplate.update("UPDATE user_accounts SET company_role = 'CUSTOM', custom_role_id = ? WHERE user_account_id = ?",
                recruiterRole, recruiter.getUserAccountId());
        projectMemberRepository.save(new ProjectMember(payflow, recruiter, ProjectMemberRole.MEMBER, null, owner));
        MockHttpSession recruiterSession = sessionOf(recruiter);
        invite(recruiterSession, "a-" + suffix + "@example.com", "ADMIN", "[]").andExpect(status().isForbidden());
        invite(recruiterSession, "a-" + suffix + "@example.com", "OWNER", "[]").andExpect(status().isForbidden());
        invite(recruiterSession, "a-" + suffix + "@example.com", "DEVELOPER",
                "[{\"projectId\":" + other.getSharedProjectId() + ",\"access\":\"WHOLE\"}]")
                .andExpect(status().isNotFound()); // no access to that project
        invite(recruiterSession, "a-" + suffix + "@example.com", "DEVELOPER",
                "[{\"projectId\":" + payflow.getSharedProjectId() + ",\"access\":\"WHOLE\"}]")
                .andExpect(status().isCreated());
        invite(sessionOf(testTenants.user(companyId, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE),
                "dev-" + suffix, null)), "b-" + suffix + "@example.com", "VIEWER", "[]")
                .andExpect(status().isForbidden()); // DEVELOPER cannot invite
    }

    @Test
    void linksExpireCanBeResentOnceAMinuteAndRevokedLinksStopWorking() throws Exception {
        MockHttpSession ownerSession = sessionOf(owner);
        String email = "late-" + suffix + "@example.com";
        Long inviteId = idOf(invite(ownerSession, email, "VIEWER", "[]"));
        String firstToken = tokenSentTo(email);
        mockMvc.perform(post("/api/v1/invites/{id}/resend", inviteId).session(ownerSession))
                .andExpect(status().isTooManyRequests());

        jdbcTemplate.update("UPDATE invites SET expires_at = ?, last_sent_at = ? WHERE invite_id = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(60)),
                java.sql.Timestamp.from(Instant.now().minusSeconds(120)), inviteId);
        new Browser().postJson("/api/v1/invites/lookup", "{\"token\":\"" + firstToken + "\"}", 410);
        mockMvc.perform(get("/api/v1/invites").session(ownerSession))
                .andExpect(jsonPath("$[0].status").value("EXPIRED"));

        mockMvc.perform(post("/api/v1/invites/{id}/resend", inviteId).session(ownerSession))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
        String secondToken = tokenSentTo(email);
        assertNotEquals(firstToken, secondToken);
        new Browser().postJson("/api/v1/invites/lookup", "{\"token\":\"" + firstToken + "\"}", 404); // replaced
        new Browser().postJson("/api/v1/invites/lookup", "{\"token\":\"" + secondToken + "\"}", 200);

        mockMvc.perform(delete("/api/v1/invites/{id}", inviteId).session(ownerSession)).andExpect(status().isNoContent());
        Browser browser = new Browser();
        browser.postJson("/api/v1/invites/lookup", "{\"token\":\"" + secondToken + "\"}", 410);
        assertEquals("This invite was withdrawn. Ask the person who invited you.", JsonPath.read(browser.last, "$.message"));
        browser.postJson("/api/v1/invites/accept", acceptBody(secondToken, "Late"), 410);
        new Browser().postJson("/api/v1/invites/lookup", "{\"token\":\"no-such-token\"}", 404);
        assertEquals(1, targetsOf(AuditEventType.INVITE_RESENT).size());
        assertEquals(1, targetsOf(AuditEventType.INVITE_REVOKED).size());
    }

    @Test
    void anExistingGithubAccountIsInvitedKeepsItsProjectsAndSignsInWithPasswordAndAuthenticator() throws Exception {
        UserAccount legacy = testTenants.user(companyId, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE),
                "legacy-" + suffix, null);
        jdbcTemplate.update("UPDATE user_accounts SET user_status = 'INVITED' WHERE user_account_id = ?",
                legacy.getUserAccountId());
        projectMemberRepository.save(new ProjectMember(other, legacy, ProjectMemberRole.MEMBER, "docs", owner));
        String email = "legacy-" + suffix + "@example.com";
        mockMvc.perform(post("/api/v1/invites").session(sessionOf(owner)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"role\":\"DEVELOPER\",\"userAccountId\":"
                                + legacy.getUserAccountId() + ",\"projects\":[{\"projectId\":"
                                + payflow.getSharedProjectId() + ",\"access\":\"WHOLE\"}]}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.forExistingAccount").value(true));

        Browser invitee = new Browser();
        invitee.postJson("/api/v1/invites/accept", acceptBody(tokenSentTo(email), "Lee Legacy"), 200);
        setUpAuthenticator(invitee);
        invitee.send(get("/api/v1/projects"), 200);
        assertEquals(2, ((List<?>) JsonPath.read(invitee.last, "$")).size()); // kept "other" (docs) + payflow
        assertEquals(List.of("docs"), JsonPath.read(invitee.last,
                "$[?(@.sharedProjectId == " + other.getSharedProjectId() + ")].mySharedFolderPath"));
        assertEquals("ACTIVE", jdbcTemplate.queryForObject(
                "SELECT user_status FROM user_accounts WHERE user_account_id = ?", String.class, legacy.getUserAccountId()));
        assertEquals(email, jdbcTemplate.queryForObject(
                "SELECT email FROM user_accounts WHERE user_account_id = ?", String.class, legacy.getUserAccountId()));
    }

    @Test
    void aWeakPasswordOrNoNameIsRefusedAndTheLinkStillWorks() throws Exception {
        String email = "weak-" + suffix + "@example.com";
        invite(sessionOf(owner), email, "VIEWER", "[]").andExpect(status().isCreated());
        String token = tokenSentTo(email);
        Browser invitee = new Browser();
        invitee.postJson("/api/v1/invites/accept", "{\"token\":\"" + token + "\",\"name\":\"W\",\"password\":\"short\"}", 400);
        invitee.postJson("/api/v1/invites/accept", "{\"token\":\"" + token + "\",\"name\":\" \",\"password\":\""
                + PASSWORD + "\"}", 400);
        invitee.postJson("/api/v1/invites/lookup", "{\"token\":\"" + token + "\"}", 200);
    }

    @Test
    void theAuthenticatorKeyShownIsTheOneCheckedEvenWhenThePageAsksTwiceAtOnce() throws Exception {
        String email = "twice-" + suffix + "@example.com";
        invite(sessionOf(owner), email, "VIEWER", "[]").andExpect(status().isCreated());
        Browser invitee = new Browser();
        invitee.postJson("/api/v1/invites/accept", acceptBody(tokenSentTo(email), "Tw Ice"), 200);

        // Like React StrictMode in development: two enrol requests at the same time, then a reload.
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<String> enrol = () -> JsonPath.read(mockMvc.perform(post("/api/v1/auth/totp/enrol")
                            .session(invitee.session).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.otpauthUri");
            List<java.util.concurrent.Future<String>> answers = pool.invokeAll(List.of(enrol, enrol));
            String first = answers.get(0).get();
            assertEquals(first, answers.get(1).get(), "both requests show the same key");
            invitee.postJson("/api/v1/auth/totp/enrol", "{}", 200);
            String reloaded = JsonPath.read(invitee.last, "$.otpauthUri");
            assertEquals(first, reloaded, "a reload shows it again instead of replacing it");
            invitee.postJson("/api/v1/auth/totp/confirm", "{\"code\":\"" + TestAuthenticator.currentCode(first) + "\"}", 200);
        } finally {
            pool.shutdownNow();
        }
        invitee.postJson("/api/v1/auth/totp/enrol", "{}", 401); // confirmed: no second set-up in this session
    }

    // ---------- helpers ----------

    /** One browser: follows the session the server hands out (it changes on accept and at sign-in). */
    private final class Browser {
        private MockHttpSession session = new MockHttpSession();
        private String last;

        MvcResult send(MockHttpServletRequestBuilder request, int expectedStatus) throws Exception {
            MvcResult result = mockMvc.perform(request.session(session)).andExpect(status().is(expectedStatus)).andReturn();
            if (result.getRequest().getSession(false) instanceof MockHttpSession current) {
                session = current;
            }
            last = result.getResponse().getContentAsString();
            return result;
        }

        MvcResult postJson(String path, String json, int expectedStatus) throws Exception {
            return send(post(path).contentType(MediaType.APPLICATION_JSON).content(json), expectedStatus);
        }
    }

    private String setUpAuthenticator(Browser browser) throws Exception {
        browser.postJson("/api/v1/auth/totp/enrol", "{}", 200);
        String otpauthUri = JsonPath.read(browser.last, "$.otpauthUri");
        browser.postJson("/api/v1/auth/totp/confirm", "{\"code\":\"" + TestAuthenticator.currentCode(otpauthUri)
                + "\"}", 200);
        return browser.last;
    }

    private SharedProject projectOwnedByOwner(String name) {
        SharedProject project = sharedProjectRepository.save(new SharedProject("acme-" + suffix, name + "-" + suffix,
                "main", owner));
        projectMemberRepository.save(new ProjectMember(project, owner, ProjectMemberRole.OWNER, null, owner));
        return project;
    }

    private MockHttpSession sessionOf(UserAccount userAccount) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        userSessionService.start(userAccount, SignInMethod.PASSWORD, request);
        return (MockHttpSession) request.getSession(false);
    }

    private ResultActions invite(MockHttpSession session, String email, String role, String projects) throws Exception {
        return mockMvc.perform(post("/api/v1/invites").session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"role\":\"" + role + "\",\"projects\":" + projects + "}"));
    }

    private static Long idOf(ResultActions created) throws Exception {
        return ((Number) JsonPath.read(created.andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString(), "$.inviteId")).longValue();
    }

    private String tokenSentTo(String email) {
        List<TestEmailSender.SentEmail> sent = testEmailSender.sentTo(email);
        var matcher = INVITE_TOKEN.matcher(sent.getLast().body());
        assertTrue(matcher.find(), "the email holds the link");
        return URLDecoder.decode(matcher.group(1), StandardCharsets.UTF_8);
    }

    private static String acceptBody(String token, String name) {
        return "{\"token\":\"" + token + "\",\"name\":\"" + name + "\",\"password\":\"" + PASSWORD + "\"}";
    }

    private List<String> targetsOf(AuditEventType auditEventType) {
        return testTenants.allRows(AuditEvent.class).stream()
                .filter(audit -> companyId.equals(audit.getCompanyId()) && audit.getAuditEventType() == auditEventType)
                .map(AuditEvent::getAuditTargetDescription).toList();
    }
}
