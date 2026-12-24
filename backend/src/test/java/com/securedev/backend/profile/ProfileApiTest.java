package com.securedev.backend.profile;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.auth.SecretBox;
import com.securedev.backend.auth.SignInMethod;
import com.securedev.backend.auth.TestAuthenticator;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.company.TestTenants;
import com.securedev.backend.github.GithubClient;
import com.securedev.backend.github.GithubOAuthService;
import com.securedev.backend.github.GithubUserAccessToken;
import com.securedev.backend.github.dto.GithubUserProfile;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Settings → Profile: own name; password change (current password checked, other sessions end); recovery codes only
 * for a current authenticator code; linking the member's GitHub identity (identity only, unique per company).
 */
@SpringBootTest(properties = "securedev.auth.legacy-github-signin=true") // O3-B2 below: until #9 removes the legacy sign-in
@AutoConfigureMockMvc
class ProfileApiTest {

    private static final String PASSWORD = "a long and unusual passphrase";
    private static final String NEW_PASSWORD = "another long unusual passphrase";
    private static final String PROFILE_PAGE = "http://localhost:5173/settings/profile?github=";

    @Autowired private MockMvc mockMvc;
    @Autowired private TestTenants testTenants;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserSessionService userSessionService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private SecretBox secretBox;
    @MockitoBean private GithubOAuthService githubOAuthService;
    @MockitoBean private GithubClient githubClient;

    private Long companyId;
    private UserAccount member;
    private byte[] totpSecret;
    private long githubUserId;

    @BeforeEach
    void memberWithPasswordAndAuthenticator() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        companyId = testTenants.newCompanyId();
        member = testTenants.user(companyId, null, null, "Dev Eloper");
        totpSecret = new byte[20];
        new SecureRandom().nextBytes(totpSecret);
        jdbcTemplate.update("UPDATE user_accounts SET email = ?, password_hash = ?, totp_secret_encrypted = ?, "
                        + "totp_confirmed_at = CURRENT_TIMESTAMP, company_role = 'DEVELOPER' WHERE user_account_id = ?",
                "dev-" + suffix + "@example.com", passwordEncoder.encode(PASSWORD), secretBox.encrypt(totpSecret),
                member.getUserAccountId());
        githubUserId = ThreadLocalRandom.current().nextLong(1L, 1_000_000_000L);
        when(githubOAuthService.getAppAuthorizationUrl(anyString())).thenAnswer(invocation ->
                "https://github.com/login/oauth/authorize?client_id=Iv-test&state="
                        + URLEncoder.encode(invocation.getArgument(0, String.class), StandardCharsets.UTF_8));
        when(githubOAuthService.exchangeAppCode("good-code")).thenReturn(new GithubUserAccessToken("user-token-value"));
        when(githubClient.getAuthenticatedUserProfile("user-token-value"))
                .thenReturn(new GithubUserProfile(githubUserId, "dev-on-github", null));
    }

    @Test
    void renameKeepsPlainTextAndIsTheMembersOwn() throws Exception {
        MockHttpSession session = sessionOf(member);
        mockMvc.perform(put("/api/v1/me/profile").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"  Dana Dev  \"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("Dana Dev"))
                .andExpect(jsonPath("$.authenticatorConfirmed").value(true));
        mockMvc.perform(put("/api/v1/me/profile").session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"Bad\\u0007Name\"}")).andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/v1/me/profile").session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"   \"}")).andExpect(status().isBadRequest());
        assertEquals(1, auditCount("PROFILE_UPDATED"));
        mockMvc.perform(get("/api/v1/me/profile")).andExpect(status().isUnauthorized());
    }

    @Test
    void aWrongCurrentPasswordIsRefusedAndARightOneEndsEveryOtherSession() throws Exception {
        MockHttpSession here = sessionOf(member);
        MockHttpSession elsewhere = sessionOf(member);
        mockMvc.perform(post("/api/v1/me/password").session(here).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"wrong guess\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Your current password is not correct"));
        assertEquals(1, auditCount("PASSWORD_CHANGE_REFUSED"));
        mockMvc.perform(post("/api/v1/me/password").session(here).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"short\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/me/password").session(here).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.endedSessions").value(1));
        mockMvc.perform(get("/api/v1/me/profile").session(here)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/me/profile").session(elsewhere)).andExpect(status().isUnauthorized());
        assertTrue(passwordEncoder.matches(NEW_PASSWORD, jdbcTemplate.queryForObject(
                "SELECT password_hash FROM user_accounts WHERE user_account_id = ?", String.class, member.getUserAccountId())));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_alerts WHERE recipient_user_account_id = ? "
                + "AND alert_type = 'PASSWORD_CHANGED'", Integer.class, member.getUserAccountId()));
    }

    @Test
    void recoveryCodesNeedACurrentAuthenticatorCodeThatWorksOnlyOnce() throws Exception {
        MockHttpSession session = sessionOf(member);
        mockMvc.perform(post("/api/v1/me/recovery-codes").session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"000000x\"}")).andExpect(status().isBadRequest());

        String previousStepCode = TestAuthenticator.codeAt(totpSecret, -1);
        String first = mockMvc.perform(post("/api/v1/me/recovery-codes").session(session)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + previousStepCode + "\"}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.recoveryCodes.length()").value(10))
                .andReturn().getResponse().getContentAsString();
        Set<String> firstHashes = codeHashes();
        mockMvc.perform(post("/api/v1/me/recovery-codes").session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + previousStepCode + "\"}")).andExpect(status().isBadRequest()); // used

        mockMvc.perform(post("/api/v1/me/recovery-codes").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + TestAuthenticator.codeAt(totpSecret, 0) + "\"}"))
                .andExpect(status().isOk());
        Set<String> secondHashes = codeHashes();
        assertEquals(10, secondHashes.size());
        secondHashes.retainAll(firstHashes);
        assertTrue(secondHashes.isEmpty(), "the earlier codes no longer work");
        assertFalse(((List<?>) JsonPath.read(first, "$.recoveryCodes")).isEmpty());
        mockMvc.perform(get("/api/v1/me/profile").session(session)).andExpect(jsonPath("$.recoveryCodesLeft").value(10));
        assertEquals(2, auditCount("RECOVERY_CODES_REGENERATED"));
    }

    @Test
    void linkingGithubStoresOnlyTheIdentityAndIsUniqueInTheCompany() throws Exception {
        MockHttpSession session = sessionOf(member);
        callback(session, startLink(session), "good-code")
                .andExpect(header().string("Location", PROFILE_PAGE + "linked"));
        assertEquals(githubUserId, jdbcTemplate.queryForObject(
                "SELECT github_user_id FROM user_accounts WHERE user_account_id = ?", Long.class, member.getUserAccountId()));
        mockMvc.perform(get("/api/v1/me/profile").session(session)).andExpect(jsonPath("$.githubLogin").value("dev-on-github"));
        assertEquals(1, auditCount("GITHUB_IDENTITY_LINKED"));

        // A teammate cannot link the same GitHub user; someone in another company can.
        UserAccount teammate = testTenants.user(companyId, null, null, "Teammate");
        MockHttpSession teammateSession = sessionOf(teammate);
        callback(teammateSession, startLink(teammateSession), "good-code")
                .andExpect(header().string("Location", PROFILE_PAGE + "taken"));
        assertNull(jdbcTemplate.queryForObject("SELECT github_user_id FROM user_accounts WHERE user_account_id = ?",
                Long.class, teammate.getUserAccountId()));
        UserAccount elsewhere = testTenants.user(testTenants.newCompanyId(), null, null, "Elsewhere");
        MockHttpSession elsewhereSession = sessionOf(elsewhere);
        callback(elsewhereSession, startLink(elsewhereSession), "good-code")
                .andExpect(header().string("Location", PROFILE_PAGE + "linked"));
    }

    @Test
    void aLinkStateOnlyWorksInTheSessionThatStartedItAndARefusalOnGithubLinksNothing() throws Exception {
        MockHttpSession session = sessionOf(member);
        String state = startLink(session);
        callback(sessionOf(member), state, "good-code").andExpect(header().string("Location", PROFILE_PAGE + "bad-state"));
        mockMvc.perform(get("/api/v1/github/callback").session(session).param("state", state).param("error", "access_denied"))
                .andExpect(status().isFound()).andExpect(header().string("Location", PROFILE_PAGE + "denied"));
        mockMvc.perform(get("/api/v1/github/callback").param("state", state).param("code", "good-code"))
                .andExpect(status().isFound()).andExpect(header().string("Location", PROFILE_PAGE + "not-signed-in"));
        assertNull(jdbcTemplate.queryForObject("SELECT github_user_id FROM user_accounts WHERE user_account_id = ?",
                Long.class, member.getUserAccountId()));
        assertEquals(2, auditCount("GITHUB_IDENTITY_LINK_REFUSED"));
    }

    @Test
    void unlinkingGithubNeedsACurrentAuthenticatorCodeAndAlertsTheMember() throws Exception {
        MockHttpSession session = sessionOf(member);
        callback(session, startLink(session), "good-code");
        mockMvc.perform(post("/api/v1/me/github-unlink").session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"12345\"}")).andExpect(status().isBadRequest());
        assertEquals(githubUserId, githubIdOf(member));

        String code = TestAuthenticator.codeAt(totpSecret, -1);
        mockMvc.perform(post("/api/v1/me/github-unlink").session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\"}")).andExpect(status().isNoContent());
        assertNull(githubIdOf(member));
        mockMvc.perform(get("/api/v1/me/profile").session(session)).andExpect(jsonPath("$.githubLogin").doesNotExist());
        assertEquals(1, auditCount("GITHUB_IDENTITY_UNLINKED"));
        assertEquals(List.of("GITHUB_IDENTITY_UNLINKED IMPORTANT /settings/profile"), jdbcTemplate.queryForList(
                "SELECT CONCAT(alert_type, ' ', severity, ' ', link_route) FROM user_alerts WHERE recipient_user_account_id = ? "
                        + "AND alert_type = 'GITHUB_IDENTITY_UNLINKED'", String.class, member.getUserAccountId()));

        // The same code twice is refused; with a fresh code, nothing linked is a conflict.
        mockMvc.perform(post("/api/v1/me/github-unlink").session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\"}")).andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/me/github-unlink").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + TestAuthenticator.codeAt(totpSecret, 0) + "\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("No GitHub account is linked"));

        // Without an authenticator there is no code to give: refused.
        UserAccount legacy = testTenants.user(companyId, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE), "legacy-login", null);
        mockMvc.perform(post("/api/v1/me/github-unlink").session(sessionOf(legacy)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"123456\"}")).andExpect(status().isConflict());
        assertEquals(1, auditCount("GITHUB_IDENTITY_UNLINKED"));
    }

    @Test
    void aLinkedGithubIdentityNeverSignsAPasswordAccountIn() throws Exception {
        // O3-B2: the legacy GitHub sign-in refuses accounts that sign in with password + authenticator.
        MockHttpSession session = sessionOf(member);
        callback(session, startLink(session), "good-code");
        when(githubOAuthService.fetchSignedInUserProfile("legacy-code"))
                .thenReturn(new GithubUserProfile(githubUserId, "dev-on-github", null));
        mockMvc.perform(get("/api/v1/github/callback").param("code", "legacy-code"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(
                        "This account signs in with its email, password and authenticator, not with GitHub."));
    }

    // ---------- helpers ----------

    private String startLink(MockHttpSession session) throws Exception {
        String body = mockMvc.perform(post("/api/v1/me/github-link").session(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String authorizeUrl = JsonPath.read(body, "$.authorizeUrl");
        return URLDecoder.decode(UriComponentsBuilder.fromUriString(authorizeUrl).build(true).getQueryParams()
                .getFirst("state"), StandardCharsets.UTF_8);
    }

    private org.springframework.test.web.servlet.ResultActions callback(MockHttpSession session, String state,
                                                                       String code) throws Exception {
        return mockMvc.perform(get("/api/v1/github/callback").session(session).param("state", state).param("code", code))
                .andExpect(status().isFound());
    }

    private Long githubIdOf(UserAccount user) {
        return jdbcTemplate.queryForObject("SELECT github_user_id FROM user_accounts WHERE user_account_id = ?", Long.class,
                user.getUserAccountId());
    }

    private Set<String> codeHashes() {
        return new HashSet<>(jdbcTemplate.queryForList("SELECT code_hash FROM recovery_codes WHERE user_account_id = ?",
                String.class, member.getUserAccountId()));
    }

    private int auditCount(String type) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_events WHERE actor_user_account_id = ? "
                + "AND audit_event_type = ?", Integer.class, member.getUserAccountId(), type);
    }

    private MockHttpSession sessionOf(UserAccount userAccount) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        userSessionService.start(userAccount, SignInMethod.PASSWORD, request);
        return (MockHttpSession) request.getSession(false);
    }
}
