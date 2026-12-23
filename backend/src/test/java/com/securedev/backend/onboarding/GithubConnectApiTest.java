package com.securedev.backend.onboarding;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditEvent;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.auth.KeyedHasher;
import com.securedev.backend.auth.SignInMethod;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.company.TestTenants;
import com.securedev.backend.github.GithubClient;
import com.securedev.backend.github.GithubCodeExchangeException;
import com.securedev.backend.github.GithubOAuthService;
import com.securedev.backend.github.GithubOrgMembership;
import com.securedev.backend.github.GithubUserAccessToken;
import com.securedev.backend.github.GithubUserInstallation;
import com.securedev.backend.github.dto.GithubUserProfile;
import com.securedev.backend.githubapp.GithubInstallation;
import com.securedev.backend.user.UserAccount;
import jakarta.servlet.http.HttpSessionEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature O4 "Connect GitHub" (option A): authorize first, user token in server memory only, poll the installations,
 * pick → checked again → linked → token discarded. O4-G1: only the account's owner or an organization owner can link.
 * GitHub is mocked; real sign-in sessions.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class GithubConnectApiTest {

    private static final String DONE_PAGE = "http://localhost:5173/onboarding/github/done?result=";
    private static final String INSTALL_PAGE = "https://github.com/apps/securedev-test-app/installations/new";
    private static final String USER_TOKEN = "ghu_connectTestUserToken";

    @Autowired private MockMvc mockMvc;
    @Autowired private TestTenants testTenants;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserSessionService userSessionService;
    @Autowired private GithubInstallState githubInstallState;
    @Autowired private GithubConnectStore githubConnectStore;
    @Autowired private KeyedHasher keyedHasher;

    @MockitoBean private GithubOAuthService githubOAuthService;
    @MockitoBean private GithubClient githubClient;

    private Long companyId;
    private UserAccount owner;
    private UserAccount member;
    private long githubUserId;
    private long ownInstallation;
    private String suffix;
    private final List<GithubUserInstallation> installationsOnGithub = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void freshCompanyAndGithub() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        companyId = testTenants.newCompanyId();
        owner = testTenants.owner(companyId, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE),
                "gc-owner-" + suffix, "Owner");
        jdbcTemplate.update("UPDATE user_accounts SET company_role = 'OWNER' WHERE user_account_id = ?",
                owner.getUserAccountId());
        member = testTenants.user(companyId, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE),
                "gc-member-" + suffix, null);
        githubUserId = ThreadLocalRandom.current().nextLong(1L, 1_000_000_000L);
        ownInstallation = ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE - 100);
        installationsOnGithub.clear();
        installationsOnGithub.add(new GithubUserInstallation(ownInstallation, githubUserId, "me-" + suffix, "User", "selected"));

        when(githubOAuthService.getAppAuthorizationUrl(anyString())).thenAnswer(invocation ->
                "https://github.com/login/oauth/authorize?client_id=Iv-test&state="
                        + URLEncoder.encode(invocation.getArgument(0, String.class), StandardCharsets.UTF_8));
        when(githubOAuthService.exchangeAppCode("good-code")).thenReturn(new GithubUserAccessToken(USER_TOKEN));
        when(githubClient.getAuthenticatedUserProfile(USER_TOKEN))
                .thenReturn(new GithubUserProfile(githubUserId, "me-" + suffix, null));
        when(githubClient.listUserInstallations(USER_TOKEN)).thenAnswer(invocation -> List.copyOf(installationsOnGithub));
    }

    @Test
    void authorizeThenPickYourOwnInstallationThenTheTokenIsGone(CapturedOutput output) throws Exception {
        MockHttpSession session = sessionOf(owner);
        mockMvc.perform(get("/api/v1/onboarding/github/connect").session(session))
                .andExpect(jsonPath("$.status").value("NONE"))
                .andExpect(jsonPath("$.installUrl").value(INSTALL_PAGE));

        String state = start(session);
        mockMvc.perform(get("/api/v1/onboarding/github/connect").session(session))
                .andExpect(jsonPath("$.status").value("AUTHORIZING"));
        callback(session, state, "good-code").andExpect(header().string("Location", INSTALL_PAGE));

        String body = mockMvc.perform(get("/api/v1/onboarding/github/connect").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.githubLogin").value("me-" + suffix))
                .andExpect(jsonPath("$.installations[0].installationId").value(ownInstallation))
                .andExpect(jsonPath("$.installations[0].accountType").value("User"))
                .andExpect(jsonPath("$.installations[0].repositorySelection").value("selected"))
                .andExpect(jsonPath("$.installations[0].linkable").value(true))
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains(USER_TOKEN), "the token never reaches the browser");
        for (String attribute : Collections.list(session.getAttributeNames())) {
            assertFalse(String.valueOf(session.getAttribute(attribute)).contains(USER_TOKEN), "nor the HTTP session");
        }
        // Still gated while choosing.
        mockMvc.perform(get("/api/v1/projects").session(session)).andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/onboarding/github/connect/installations/{id}", ownInstallation).session(session))
                .andExpect(status().isNoContent());
        assertEquals(companyId, installationRow(ownInstallation).orElseThrow().getCompanyId());
        mockMvc.perform(get("/api/v1/me").session(session))
                .andExpect(jsonPath("$.onboarding.nextStep").value("CHOOSE_REPOSITORIES"));
        mockMvc.perform(get("/api/v1/onboarding/github/connect").session(session))
                .andExpect(jsonPath("$.status").value("NONE")); // token discarded
        assertTrue(githubConnectStore.find(userSessionIdOf(session)).isEmpty());

        assertEquals(1, auditsOf(AuditEventType.GITHUB_CONNECT_STARTED).size());
        assertEquals(List.of("GitHub user me-" + suffix), targetsOf(AuditEventType.GITHUB_CONNECT_AUTHORIZED));
        assertEquals(List.of("installation #" + ownInstallation + " (me-" + suffix + ")"),
                targetsOf(AuditEventType.GITHUB_INSTALLATION_LINKED));
        assertFalse(output.getAll().contains(USER_TOKEN), "nor the log");
    }

    @Test
    void onlyTheAccountsOwnerOrAnOrganizationOwnerCanLinkAndOtherCompaniesInstallationsAreLocked() throws Exception {
        long base = ownInstallation;
        installationsOnGithub.add(new GithubUserInstallation(base + 1, githubUserId + 1, "someone-else", "User", "all"));
        installationsOnGithub.add(new GithubUserInstallation(base + 2, 900L, "org-i-own", "Organization", "all"));
        installationsOnGithub.add(new GithubUserInstallation(base + 3, 901L, "org-i-am-in", "Organization", "all"));
        installationsOnGithub.add(new GithubUserInstallation(base + 4, 902L, "org-not-accepted", "Organization", "all"));
        installationsOnGithub.add(new GithubUserInstallation(base + 5, 903L, "an-enterprise", "Enterprise", "all"));
        installationsOnGithub.add(new GithubUserInstallation(base + 6, githubUserId, "me-" + suffix, "User", "all"));
        testTenants.linkGithubInstallation(testTenants.newCompanyId(), base + 6);
        when(githubClient.getOrgMembership(USER_TOKEN, "org-i-own")).thenReturn(GithubOrgMembership.OWNER);
        when(githubClient.getOrgMembership(USER_TOKEN, "org-i-am-in")).thenReturn(GithubOrgMembership.NOT_OWNER);
        when(githubClient.getOrgMembership(USER_TOKEN, "org-not-accepted"))
                .thenReturn(GithubOrgMembership.PERMISSION_NOT_ACCEPTED);
        MockHttpSession session = sessionOf(owner);
        callback(session, start(session), "good-code");

        mockMvc.perform(get("/api/v1/onboarding/github/connect").session(session))
                .andExpect(jsonPath("$.installations.length()").value(7))
                .andExpect(jsonPath("$.installations[0].reason").doesNotExist())
                .andExpect(jsonPath("$.installations[1].reason").value("NOT_OWNER"))
                .andExpect(jsonPath("$.installations[2].linkable").value(true))
                .andExpect(jsonPath("$.installations[3].reason").value("NOT_OWNER"))
                .andExpect(jsonPath("$.installations[4].reason").value("ORG_PERMISSION_NOT_ACCEPTED"))
                .andExpect(jsonPath("$.installations[5].reason").value("UNSUPPORTED_ACCOUNT"))
                .andExpect(jsonPath("$.installations[6].reason").value("LINKED_ELSEWHERE"));

        choose(session, base + 1).andExpect(status().isForbidden());
        choose(session, base + 3).andExpect(status().isForbidden());
        choose(session, base + 4).andExpect(status().isForbidden());
        choose(session, base + 5).andExpect(status().isForbidden());
        choose(session, base + 6).andExpect(status().isConflict());
        choose(session, base + 99).andExpect(status().isBadRequest()); // not listed for this user
        assertTrue(installationRow(base + 1).isEmpty() && installationRow(base + 3).isEmpty());
        assertEquals(List.of("choose: not owner", "choose: not owner", "choose: org permission not accepted",
                "choose: unsupported account", "choose: linked elsewhere"),
                targetsOf(AuditEventType.GITHUB_INSTALLATION_REFUSED));

        choose(session, base + 2).andExpect(status().isNoContent()); // an organization this user owns
        assertEquals(companyId, installationRow(base + 2).orElseThrow().getCompanyId());
    }

    @Test
    void thePickIsCheckedAgainWithGithubRightBeforeLinking() throws Exception {
        MockHttpSession session = sessionOf(owner);
        callback(session, start(session), "good-code");
        mockMvc.perform(get("/api/v1/onboarding/github/connect").session(session))
                .andExpect(jsonPath("$.installations[0].linkable").value(true));

        installationsOnGithub.clear(); // uninstalled on GitHub meanwhile
        choose(session, ownInstallation).andExpect(status().isBadRequest());
        installationsOnGithub.add(new GithubUserInstallation(ownInstallation, githubUserId, "me", "User", "all"));
        testTenants.linkGithubInstallation(testTenants.newCompanyId(), ownInstallation); // another company was faster
        choose(session, ownInstallation).andExpect(status().isConflict());
        assertFalse(installationRow(ownInstallation).orElseThrow().getCompanyId().equals(companyId));
    }

    @Test
    void githubIsAskedAtMostEveryThreeSecondsWhileThePagePolls() throws Exception {
        MockHttpSession session = sessionOf(owner);
        callback(session, start(session), "good-code");
        for (int poll = 0; poll < 5; poll++) {
            mockMvc.perform(get("/api/v1/onboarding/github/connect").session(session))
                    .andExpect(jsonPath("$.status").value("READY"));
        }
        verify(githubClient, times(1)).listUserInstallations(USER_TOKEN);
    }

    @Test
    void theStateBelongsToThisSessionsConnectAndIsUsedOnce() throws Exception {
        MockHttpSession session = sessionOf(owner);
        String state = start(session);

        callback(session, state.substring(0, state.length() - 2) + "xx", "good-code")
                .andExpect(header().string("Location", DONE_PAGE + "bad-state")); // signature
        callback(session, "not-a-state", "good-code").andExpect(header().string("Location", DONE_PAGE + "bad-state"));
        String nonce = githubConnectStore.find(userSessionIdOf(session)).orElseThrow().nonce;
        callback(session, githubInstallState.issue(testTenants.newCompanyId(), owner.getUserAccountId(), nonce),
                "good-code").andExpect(header().string("Location", DONE_PAGE + "bad-state")); // other company
        GithubInstallState elevenMinutesAgo = new GithubInstallState(keyedHasher,
                Clock.fixed(Instant.now().minusSeconds(11 * 60), ZoneOffset.UTC));
        callback(session, elevenMinutesAgo.issue(companyId, owner.getUserAccountId(), nonce), "good-code")
                .andExpect(header().string("Location", DONE_PAGE + "bad-state")); // expired
        // The same owner in another browser (another sign-in session) cannot use this state.
        callback(sessionOf(owner), state, "good-code").andExpect(header().string("Location", DONE_PAGE + "bad-state"));
        // The member cannot use the owner's state either.
        callback(sessionOf(member), state, "good-code").andExpect(header().string("Location", DONE_PAGE + "bad-state"));
        // Not signed in: nothing is asked of GitHub.
        mockMvc.perform(get("/api/v1/github/callback").param("state", state).param("code", "good-code"))
                .andExpect(header().string("Location", DONE_PAGE + "not-signed-in"));
        verify(githubOAuthService, never()).exchangeAppCode(anyString());

        callback(session, state, "good-code").andExpect(header().string("Location", INSTALL_PAGE));
        callback(session, state, "good-code").andExpect(header().string("Location", DONE_PAGE + "bad-state")); // once
        verify(githubOAuthService, times(1)).exchangeAppCode("good-code");
        assertEquals(7, targetsOf(AuditEventType.GITHUB_INSTALLATION_REFUSED).stream()
                .filter("callback: bad state"::equals).count());
    }

    @Test
    void aRefusedAuthorizationOrAGithubErrorEndsTheConnectWithAReason() throws Exception {
        MockHttpSession session = sessionOf(owner);
        mockMvc.perform(get("/api/v1/github/callback").session(session).param("state", start(session))
                        .param("error", "access_denied"))
                .andExpect(header().string("Location", DONE_PAGE + "denied"));
        when(githubOAuthService.exchangeAppCode("bad-code"))
                .thenThrow(new GithubCodeExchangeException("incorrect_client_credentials"));
        callback(session, start(session), "bad-code").andExpect(header().string("Location", DONE_PAGE + "github-error"));
        mockMvc.perform(get("/api/v1/onboarding/github/connect").session(session))
                .andExpect(jsonPath("$.status").value("NONE"));
        assertEquals(List.of("callback: not authorized on GitHub",
                        "callback: github error (incorrect_client_credentials)"),
                targetsOf(AuditEventType.GITHUB_INSTALLATION_REFUSED));
        assertTrue(installationRowsOfCompany().isEmpty());
    }

    @Test
    void aConnectEndsAfterFifteenMinutesOnCancelAndOnSignOut() throws Exception {
        MockHttpSession session = sessionOf(owner);
        callback(session, start(session), "good-code");
        String userSessionId = userSessionIdOf(session);
        GithubConnectStore.PendingConnect pending = githubConnectStore.find(userSessionId).orElseThrow();
        GithubConnectStore.PendingConnect expired = new GithubConnectStore.PendingConnect(pending.companyId,
                pending.userAccountId, userSessionId, pending.nonce, Instant.now().minusSeconds(1));
        expired.userAccessToken = pending.userAccessToken;
        githubConnectStore.put(expired, Instant.now().minusSeconds(60));
        choose(session, ownInstallation).andExpect(status().isGone());
        mockMvc.perform(get("/api/v1/onboarding/github/connect").session(session))
                .andExpect(jsonPath("$.status").value("EXPIRED"));
        mockMvc.perform(get("/api/v1/onboarding/github/connect").session(session))
                .andExpect(jsonPath("$.status").value("NONE"));

        start(session);
        mockMvc.perform(delete("/api/v1/onboarding/github/connect").session(session)).andExpect(status().isNoContent());
        assertTrue(githubConnectStore.find(userSessionId).isEmpty());

        callback(session, start(session), "good-code");
        githubConnectStore.sessionDestroyed(new HttpSessionEvent(session)); // what sign-out does
        assertTrue(githubConnectStore.find(userSessionId).isEmpty());
        assertTrue(installationRowsOfCompany().isEmpty());
    }

    @Test
    void anInstallRedirectWithoutOurStateOnlyTellsThePageToCheckAgain() throws Exception {
        MockHttpSession session = sessionOf(owner);
        mockMvc.perform(get("/api/v1/github/callback").session(session)
                        .param("installation_id", String.valueOf(ownInstallation)).param("setup_action", "install")
                        .param("code", "good-code"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", DONE_PAGE + "installed"));
        verify(githubOAuthService, never()).exchangeAppCode(anyString());
        verify(githubOAuthService, never()).fetchSignedInUserProfile(anyString());
        assertTrue(installationRowsOfCompany().isEmpty(), "an installation_id from the browser is never trusted");
    }

    @Test
    void membersCannotConnect() throws Exception {
        MockHttpSession session = sessionOf(member);
        mockMvc.perform(post("/api/v1/onboarding/github/connect").session(session)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/onboarding/github/connect").session(session)).andExpect(status().isForbidden());
        choose(session, ownInstallation).andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/onboarding/github/connect").session(session)).andExpect(status().isForbidden());
    }

    // ---------- helpers ----------

    private MockHttpSession sessionOf(UserAccount userAccount) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        userSessionService.start(userAccount, SignInMethod.PASSWORD, request);
        return (MockHttpSession) request.getSession(false);
    }

    private static String userSessionIdOf(MockHttpSession session) {
        return (String) session.getAttribute(UserSessionService.USER_SESSION_ID_KEY);
    }

    private String start(MockHttpSession session) throws Exception {
        String body = mockMvc.perform(post("/api/v1/onboarding/github/connect").session(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String authorizeUrl = JsonPath.read(body, "$.authorizeUrl");
        return URLDecoder.decode(UriComponentsBuilder.fromUriString(authorizeUrl).build(true).getQueryParams()
                .getFirst("state"), StandardCharsets.UTF_8);
    }

    private org.springframework.test.web.servlet.ResultActions callback(MockHttpSession session, String state,
                                                                       String code) throws Exception {
        return mockMvc.perform(get("/api/v1/github/callback").session(session).param("state", state)
                .param("code", code)).andExpect(status().isFound());
    }

    private org.springframework.test.web.servlet.ResultActions choose(MockHttpSession session, long installationId)
            throws Exception {
        return mockMvc.perform(post("/api/v1/onboarding/github/connect/installations/{id}", installationId)
                .session(session));
    }

    private Optional<GithubInstallation> installationRow(long installationId) {
        return testTenants.allRows(GithubInstallation.class).stream()
                .filter(row -> row.getGithubInstallationId().equals(installationId)).findFirst();
    }

    private List<GithubInstallation> installationRowsOfCompany() {
        return testTenants.allRows(GithubInstallation.class).stream()
                .filter(row -> row.getCompanyId().equals(companyId)).toList();
    }

    private List<AuditEvent> auditsOf(AuditEventType auditEventType) {
        return testTenants.allRows(AuditEvent.class).stream()
                .filter(audit -> companyId.equals(audit.getCompanyId()) && audit.getAuditEventType() == auditEventType)
                .sorted(java.util.Comparator.comparing(AuditEvent::getAuditEventId))
                .toList();
    }

    private List<String> targetsOf(AuditEventType auditEventType) {
        return auditsOf(auditEventType).stream().map(AuditEvent::getAuditTargetDescription).toList();
    }
}
