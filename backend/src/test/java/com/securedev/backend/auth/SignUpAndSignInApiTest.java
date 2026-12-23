package com.securedev.backend.auth;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.email.TestEmailSender;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature O2 end to end through the API with real sessions (one browser = one session holder): sign-up, email code,
 * company, authenticator, recovery codes; sign-out; sign-in with one identical error for every first-step failure;
 * second step by authenticator (no replay), recovery code (single use) and email code (user told); lockout; password
 * reset (all sessions end, authenticator still required); my sessions; nothing secret stored in clear.
 */
@SpringBootTest(properties = {
        "securedev.auth.login-attempts-per-minute-per-ip=1000",
        "securedev.auth.login-attempts-per-minute-per-company=1000"})
@AutoConfigureMockMvc
class SignUpAndSignInApiTest {

    private static final Pattern SIX_DIGITS = Pattern.compile("\\b(\\d{6})\\b");
    private static final Pattern RESET_TOKEN = Pattern.compile("reset-password\\?token=([A-Za-z0-9_-]+)");
    private static final String PASSWORD = "a long and unusual passphrase";

    @Autowired private MockMvc mockMvc;
    @Autowired private TestEmailSender testEmailSender;
    @Autowired private JdbcTemplate jdbcTemplate;

    /** One browser: follows the session the server hands out (it changes at sign-in and sign-out). */
    private final class Browser {
        private MockHttpSession session = new MockHttpSession();

        MvcResult send(MockHttpServletRequestBuilder request, int expectedStatus) throws Exception {
            MvcResult result = mockMvc.perform(request.session(session)).andExpect(status().is(expectedStatus)).andReturn();
            if (result.getRequest().getSession(false) instanceof MockHttpSession current) {
                session = current;
            }
            return result;
        }

        MvcResult postJson(String path, String json, int expectedStatus) throws Exception {
            return send(post(path).contentType(MediaType.APPLICATION_JSON).content(json), expectedStatus);
        }
    }

    record Account(String slug, String email, byte[] totpSecret, List<String> recoveryCodes, Browser browser) {
    }

    @Test
    void aNewCompanySignsUpSetsUpAnAuthenticatorAndSignsIn() throws Exception {
        Account account = signUpNewCompany("Acme Labs " + UUID.randomUUID().toString().substring(0, 6));

        // Signed in right after the authenticator: /me works; the company and its owner exist; nothing in clear.
        account.browser().send(get("/api/v1/users/me"), 200);
        Map<String, Object> owner = jdbcTemplate.queryForMap("SELECT u.password_hash, u.totp_secret_encrypted, "
                + "u.company_role, u.user_status, c.business_type, c.country FROM user_accounts u JOIN companies c "
                + "ON c.company_id = u.company_id WHERE c.slug = ?", account.slug());
        assertTrue(((String) owner.get("PASSWORD_HASH")).startsWith("$argon2id$"));
        assertFalse(((String) owner.get("TOTP_SECRET_ENCRYPTED")).contains(Base32.encode(account.totpSecret())));
        assertEquals("OWNER", owner.get("COMPANY_ROLE"));
        assertEquals("ACTIVE", owner.get("USER_STATUS"));
        assertEquals("SOFTWARE_AGENCY", owner.get("BUSINESS_TYPE"));
        assertEquals(10, account.recoveryCodes().size());
        List<String> storedHashes = jdbcTemplate.queryForList("SELECT r.code_hash FROM recovery_codes r JOIN "
                + "companies c ON c.company_id = r.company_id WHERE c.slug = ?", String.class, account.slug());
        assertEquals(10, storedHashes.size());
        assertTrue(storedHashes.stream().noneMatch(account.recoveryCodes()::contains), "only hashes are stored");

        // Sign out: the session is gone.
        account.browser().send(post("/api/v1/auth/logout"), 204);
        account.browser().send(get("/api/v1/users/me"), 401);
    }

    @Test
    void everyFirstStepFailureLooksTheSameAndTheSecondStepNeverReplaysACode() throws Exception {
        Account account = signUpNewCompany("Beta Works " + UUID.randomUUID().toString().substring(0, 6));
        Browser browser = new Browser();

        String unknownCompany = loginBody("no-such-company", account.email(), PASSWORD);
        String unknownEmail = loginBody(account.slug(), "nobody@example.com", PASSWORD);
        String wrongPassword = loginBody(account.slug(), account.email(), "a different long passphrase");
        for (String failingLogin : List.of(unknownCompany, unknownEmail, wrongPassword)) {
            browser.postJson("/api/v1/auth/login", failingLogin, 401);
        }
        String firstError = browser.postJson("/api/v1/auth/login", unknownCompany, 401).getResponse().getContentAsString();
        assertEquals(SignInService.BAD_CREDENTIALS_MESSAGE, JsonPath.read(firstError, "$.message"));
        assertEquals(firstError.replace("no-such-company", ""), browser.postJson("/api/v1/auth/login",
                wrongPassword, 401).getResponse().getContentAsString().replace("no-such-company", ""));

        // Password right: a ticket, not a session.
        String ticket = startSignIn(browser, account);
        browser.send(get("/api/v1/users/me"), 401);
        // The code that confirmed the authenticator (its time step is recorded) is never accepted again.
        long step = jdbcTemplate.queryForObject("SELECT u.totp_last_used_step FROM user_accounts u JOIN companies c "
                + "ON c.company_id = u.company_id WHERE c.slug = ?", Long.class, account.slug());
        browser.postJson("/api/v1/auth/login/mfa", mfaBody(ticket, "totp", Totp.codeAt(account.totpSecret(), step)), 401);
        browser.postJson("/api/v1/auth/login/mfa", mfaBody(ticket, "totp", Totp.codeAt(account.totpSecret(), step + 1)), 204);
        browser.send(get("/api/v1/users/me"), 200);
        // The ticket is single use.
        browser.postJson("/api/v1/auth/login/mfa", mfaBody(ticket, "totp", Totp.codeAt(account.totpSecret(), step + 1)), 401);
    }

    @Test
    void recoveryCodesWorkOnceAndTheEmailBackupCodeTellsTheUser() throws Exception {
        Account account = signUpNewCompany("Gamma Co " + UUID.randomUUID().toString().substring(0, 6));
        Browser browser = new Browser();

        String recoveryCode = account.recoveryCodes().getFirst();
        browser.postJson("/api/v1/auth/login/mfa", mfaBody(startSignIn(browser, account), "recoveryCode",
                recoveryCode.toUpperCase()), 204);
        browser.send(get("/api/v1/users/me"), 200);
        browser.postJson("/api/v1/auth/login/mfa", mfaBody(startSignIn(browser, account), "recoveryCode", recoveryCode),
                401);

        String ticket = startSignIn(browser, account);
        browser.postJson("/api/v1/auth/login/email-code", "{\"ticket\":\"" + ticket + "\"}", 204);
        browser.postJson("/api/v1/auth/login/email-code", "{\"ticket\":\"" + ticket + "\"}", 429); // 60 s apart
        String emailCode = testEmailSender.latest(account.email(), "Your SecureDev sign-in code", SIX_DIGITS)
                .orElseThrow();
        browser.postJson("/api/v1/auth/login/mfa", mfaBody(ticket, "emailCode", emailCode), 204);
        assertEquals(1, testEmailSender.sentTo(account.email()).stream()
                .filter(email -> email.subject().equals("Your SecureDev backup sign-in code was used")).count());
        assertEquals(List.of(1, 1, 1), List.of(audits(account, "BACKUP_EMAIL_CODE_USED"),
                audits(account, "LOGIN_EMAIL_CODE_SENT"), audits(account, "RECOVERY_CODE_USED")));
    }

    @Test
    void fiveWrongPasswordsLockTheAccountWithTheSameAnswer() throws Exception {
        Account account = signUpNewCompany("Delta Ltd " + UUID.randomUUID().toString().substring(0, 6));
        Browser browser = new Browser();
        for (int attempt = 0; attempt < 5; attempt++) {
            browser.postJson("/api/v1/auth/login", loginBody(account.slug(), account.email(), "not the passphrase!!"), 401);
        }
        MvcResult locked = browser.postJson("/api/v1/auth/login", loginBody(account.slug(), account.email(), PASSWORD), 401);
        assertEquals(SignInService.BAD_CREDENTIALS_MESSAGE, JsonPath.read(locked.getResponse().getContentAsString(),
                "$.message"));
        assertEquals(1, audits(account, "ACCOUNT_LOCKED"));
    }

    @Test
    void aPasswordResetEndsEverySessionAndStillNeedsTheAuthenticator() throws Exception {
        Account account = signUpNewCompany("Epsilon Inc " + UUID.randomUUID().toString().substring(0, 6));
        Browser otherBrowser = new Browser();
        otherBrowser.postJson("/api/v1/auth/login/mfa", mfaBody(startSignIn(otherBrowser, account), "recoveryCode",
                account.recoveryCodes().get(1)), 204);
        // My sessions: two browsers; end the other one, keep this one.
        String sessions = account.browser().send(get("/api/v1/me/sessions"), 200).getResponse().getContentAsString();
        assertEquals(2, (int) JsonPath.read(sessions, "$.length()"));
        account.browser().send(post("/api/v1/me/sessions/end-others"), 200);
        otherBrowser.send(get("/api/v1/users/me"), 401);
        account.browser().send(get("/api/v1/users/me"), 200);

        Browser forgetful = new Browser();
        forgetful.postJson("/api/v1/auth/password/forgot", "{\"slug\":\"" + account.slug() + "\",\"email\":\""
                + account.email() + "\"}", 202);
        forgetful.postJson("/api/v1/auth/password/forgot", "{\"slug\":\"" + account.slug()
                + "\",\"email\":\"nobody@example.com\"}", 202); // same answer for no such account
        String token = testEmailSender.latest(account.email(), "Reset your SecureDev password", RESET_TOKEN).orElseThrow();
        forgetful.postJson("/api/v1/auth/password/reset", "{\"token\":\"" + token + "\",\"password\":\"short\"}", 400);
        String newPassword = "another unusual passphrase";
        forgetful.postJson("/api/v1/auth/password/reset", "{\"token\":\"" + token + "\",\"password\":\""
                + newPassword + "\"}", 204);
        forgetful.postJson("/api/v1/auth/password/reset", "{\"token\":\"" + token + "\",\"password\":\""
                + newPassword + "\"}", 400); // single use

        account.browser().send(get("/api/v1/users/me"), 401); // every session ended
        forgetful.postJson("/api/v1/auth/login", loginBody(account.slug(), account.email(), PASSWORD), 401);
        String afterReset = forgetful.postJson("/api/v1/auth/login", loginBody(account.slug(), account.email(),
                newPassword), 200).getResponse().getContentAsString();
        assertNotNull(JsonPath.read(afterReset, "$.ticket"), "the authenticator is still required");
        forgetful.send(get("/api/v1/users/me"), 401);
        assertEquals(1, audits(account, "PASSWORD_RESET"));
    }

    /** O2-G2: right password, no authenticator yet: an email code to the account first; the password alone never enrols. */
    @Test
    void aPasswordAloneNeverSetsUpAnAuthenticator() throws Exception {
        // An owner who left before setting up the authenticator.
        String email = "late-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        String slug = CompanyDetailsRules.suggestSlug("Iota " + UUID.randomUUID().toString().substring(0, 6));
        Browser signUpBrowser = verifiedSignUp(email);
        signUpBrowser.postJson("/api/v1/companies", companyBody("Iota", slug), 201);

        Browser browser = new Browser();
        String started = browser.postJson("/api/v1/auth/login", loginBody(slug, email, PASSWORD), 200)
                .getResponse().getContentAsString();
        assertEquals(true, JsonPath.read(started, "$.authenticatorSetupRequired"));
        String ticket = JsonPath.read(started, "$.ticket");
        // The password alone: no enrolment, no sign-in, not even with this ticket at the second step.
        browser.postJson("/api/v1/auth/totp/enrol", "{}", 401);
        browser.postJson("/api/v1/auth/login/mfa", mfaBody(ticket, "totp", "123456"), 401);
        browser.send(get("/api/v1/users/me"), 401);
        // The emailed code (to the account's own address) is the only way on.
        String emailCode = testEmailSender.latest(email, "Your SecureDev sign-in code", SIX_DIGITS).orElseThrow();
        browser.postJson("/api/v1/auth/login/enrolment-code", mfaBody(ticket, "emailCode",
                emailCode.equals("000000") ? "111111" : "000000"), 401);
        browser.postJson("/api/v1/auth/login/email-code", "{\"ticket\":\"" + ticket + "\"}", 429); // 60 s apart
        browser.postJson("/api/v1/auth/login/enrolment-code", mfaBody(ticket, "emailCode", emailCode), 204);
        browser.send(get("/api/v1/users/me"), 401); // still not signed in
        String otpauthUri = JsonPath.read(browser.postJson("/api/v1/auth/totp/enrol", "{}", 200)
                .getResponse().getContentAsString(), "$.otpauthUri");
        byte[] secret = Base32.decode(queryValue(otpauthUri, "secret"));
        browser.postJson("/api/v1/auth/totp/confirm", "{\"code\":\"" + Totp.codeAt(secret, Totp.stepAt(Instant.now()))
                + "\"}", 200);
        browser.send(get("/api/v1/users/me"), 200);
        // The ticket was single use.
        browser.postJson("/api/v1/auth/login/enrolment-code", mfaBody(ticket, "emailCode", emailCode), 401);
        Account account = new Account(slug, email, secret, List.of(), browser);
        assertEquals(List.of(1, 1), List.of(audits(account, "ENROLMENT_EMAIL_CODE_USED"),
                audits(account, "LOGIN_EMAIL_CODE_SENT")));
    }

    /** A normal sign-in ticket (authenticator set up) never opens the enrolment step. */
    @Test
    void aNormalTicketCannotReachAuthenticatorSetup() throws Exception {
        Account account = signUpNewCompany("Kappa " + UUID.randomUUID().toString().substring(0, 6));
        Browser browser = new Browser();
        String ticket = startSignIn(browser, account);
        browser.postJson("/api/v1/auth/login/email-code", "{\"ticket\":\"" + ticket + "\"}", 204);
        String emailCode = testEmailSender.latest(account.email(), "Your SecureDev sign-in code", SIX_DIGITS)
                .orElseThrow();
        browser.postJson("/api/v1/auth/login/enrolment-code", mfaBody(ticket, "emailCode", emailCode), 401);
        browser.postJson("/api/v1/auth/totp/enrol", "{}", 401);
    }

    @Test
    void signUpStepsCheckTheirOrderCodesAndCompanyRules() throws Exception {
        Browser browser = new Browser();
        // No sign-up in this session: the later steps are refused.
        browser.postJson("/api/v1/auth/verify-email", "{\"code\":\"123456\"}", 401);
        browser.postJson("/api/v1/companies", companyBody("Zeta", "zeta-co"), 401);
        browser.postJson("/api/v1/auth/totp/enrol", "{}", 401);
        // Weak or common passwords are refused before anything is stored.
        browser.postJson("/api/v1/auth/signup", "{\"name\":\"Z\",\"email\":\"z@example.com\",\"password\":\"short\"}", 400);
        browser.postJson("/api/v1/auth/signup", "{\"name\":\"Z\",\"email\":\"z@example.com\",\"password\":\"password1234\"}", 400);

        String email = "zeta-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
        browser.postJson("/api/v1/auth/signup", "{\"name\":\"Zed\",\"email\":\"" + email + "\",\"password\":\""
                + PASSWORD + "\"}", 201);
        browser.postJson("/api/v1/companies", companyBody("Zeta", "zeta-co"), 401); // email not verified yet
        browser.postJson("/api/v1/auth/verify-email/resend", "{}", 429); // 60 s after the first code
        for (int attempt = 0; attempt < 5; attempt++) {
            browser.postJson("/api/v1/auth/verify-email", "{\"code\":\"000000\"}", 400);
        }
        String code = testEmailSender.latest(email, "Your SecureDev code", SIX_DIGITS).orElseThrow();
        MvcResult usedUp = browser.postJson("/api/v1/auth/verify-email", "{\"code\":\"" + code + "\"}", 400);
        assertEquals(SignupService.CODE_EXPIRED_MESSAGE, JsonPath.read(usedUp.getResponse().getContentAsString(),
                "$.message"));
    }

    @Test
    void companySlugsAreCheckedAndUnique() throws Exception {
        Account first = signUpNewCompany("Theta " + UUID.randomUUID().toString().substring(0, 6));
        Browser browser = verifiedSignUp("theta-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com");
        browser.send(get("/api/v1/companies/slug-availability").param("slug", first.slug()), 200);
        assertEquals(false, JsonPath.read(browser.send(get("/api/v1/companies/slug-availability")
                .param("slug", first.slug()), 200).getResponse().getContentAsString(), "$.available"));
        assertEquals("This short name is reserved", JsonPath.read(browser.send(get("/api/v1/companies/slug-availability")
                .param("slug", "admin"), 200).getResponse().getContentAsString(), "$.reason"));
        browser.postJson("/api/v1/companies", companyBody("Theta", first.slug()), 409);
        browser.postJson("/api/v1/companies", companyBody("Theta", "admin"), 400);
        browser.postJson("/api/v1/companies", companyBody("Theta", "Bad Slug"), 400);
        browser.postJson("/api/v1/companies", companyBody("", "theta-ok"), 400);
    }

    // ---------- helpers ----------

    private Browser verifiedSignUp(String email) throws Exception {
        Browser browser = new Browser();
        browser.postJson("/api/v1/auth/signup", "{\"name\":\"Owner\",\"email\":\"" + email + "\",\"password\":\""
                + PASSWORD + "\"}", 201);
        browser.postJson("/api/v1/auth/verify-email", "{\"code\":\"" + (wrongCodeFor(email)) + "\"}", 400);
        String code = testEmailSender.latest(email, "Your SecureDev code", SIX_DIGITS).orElseThrow();
        browser.postJson("/api/v1/auth/verify-email", "{\"code\":\"" + code + "\"}", 204);
        return browser;
    }

    private String wrongCodeFor(String email) {
        String code = testEmailSender.latest(email, "Your SecureDev code", SIX_DIGITS).orElseThrow();
        return code.equals("000000") ? "111111" : "000000";
    }

    private Account signUpNewCompany(String companyName) throws Exception {
        String email = "owner-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        Browser browser = verifiedSignUp(email);
        String slug = CompanyDetailsRules.suggestSlug(companyName);
        String company = browser.postJson("/api/v1/companies", companyBody(companyName, ""), 201)
                .getResponse().getContentAsString();
        assertEquals(slug, JsonPath.read(company, "$.slug"));
        browser.send(get("/api/v1/users/me"), 401); // not signed in before the authenticator

        String otpauthUri = JsonPath.read(browser.postJson("/api/v1/auth/totp/enrol", "{}", 200)
                .getResponse().getContentAsString(), "$.otpauthUri");
        byte[] secret = Base32.decode(queryValue(otpauthUri, "secret"));
        String confirmed = browser.postJson("/api/v1/auth/totp/confirm", "{\"code\":\""
                + Totp.codeAt(secret, Totp.stepAt(Instant.now())) + "\"}", 200).getResponse().getContentAsString();
        List<String> recoveryCodes = JsonPath.read(confirmed, "$.recoveryCodes");
        return new Account(slug, email, secret, recoveryCodes, browser);
    }

    private String startSignIn(Browser browser, Account account) throws Exception {
        String started = browser.postJson("/api/v1/auth/login", loginBody(account.slug(), account.email(), PASSWORD), 200)
                .getResponse().getContentAsString();
        assertEquals(false, JsonPath.read(started, "$.authenticatorSetupRequired"));
        return JsonPath.read(started, "$.ticket");
    }

    private int audits(Account account, String auditEventType) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_events a JOIN companies c ON c.company_id = "
                + "a.company_id WHERE c.slug = ? AND a.audit_event_type = ?", Integer.class, account.slug(), auditEventType);
    }

    private static String loginBody(String slug, String email, String password) {
        return "{\"slug\":\"" + slug + "\",\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private static String mfaBody(String ticket, String method, String code) {
        return "{\"ticket\":\"" + ticket + "\",\"" + method + "\":\"" + code + "\"}";
    }

    private static String companyBody(String name, String slug) {
        return "{\"name\":\"" + name + "\",\"slug\":\"" + slug + "\",\"businessType\":\"SOFTWARE_AGENCY\","
                + "\"country\":\"IN\",\"timeZone\":\"Asia/Kolkata\",\"teamSize\":\"6-20\"}";
    }

    private static String queryValue(String uri, String name) {
        for (String parameter : URI.create(uri).getRawQuery().split("&")) {
            if (parameter.startsWith(name + "=")) {
                return parameter.substring(name.length() + 1);
            }
        }
        throw new AssertionError("no " + name);
    }
}
