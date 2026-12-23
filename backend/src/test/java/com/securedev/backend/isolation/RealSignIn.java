package com.securedev.backend.isolation;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.auth.TestAuthenticator;
import com.securedev.backend.email.TestEmailSender;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.UUID;
import java.util.regex.Pattern;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature O5: the company sign-in exactly as a browser does it — sign up, verify the email code, create the company,
 * set up the authenticator; later password + authenticator code. The session follows what the server hands out.
 */
final class RealSignIn {

    static final String PASSWORD = "a long and unusual passphrase";
    private static final Pattern SIX_DIGITS = Pattern.compile("\\b(\\d{6})\\b");

    /** One browser: keeps the session the server hands out (it changes at sign-in). */
    static final class Browser {
        private final MockMvc mockMvc;
        private MockHttpSession session = new MockHttpSession();

        Browser(MockMvc mockMvc) {
            this.mockMvc = mockMvc;
        }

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

        MockHttpSession session() {
            return session;
        }
    }

    /** A signed-up company's owner: how to sign in again. */
    record Account(String slug, String email, String otpauthUri) {
    }

    private final MockMvc mockMvc;
    private final TestEmailSender testEmailSender;

    RealSignIn(MockMvc mockMvc, TestEmailSender testEmailSender) {
        this.mockMvc = mockMvc;
        this.testEmailSender = testEmailSender;
    }

    /** A new company and its owner, signed up through the API (the browser ends signed in). */
    Account signUpCompany(String companyName) throws Exception {
        String email = "owner-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        Browser browser = new Browser(mockMvc);
        browser.postJson("/api/v1/auth/signup", "{\"name\":\"Owner\",\"email\":\"" + email + "\",\"password\":\""
                + PASSWORD + "\"}", 201);
        String code = testEmailSender.latest(email, "Your SecureDev code", SIX_DIGITS).orElseThrow();
        browser.postJson("/api/v1/auth/verify-email", "{\"code\":\"" + code + "\"}", 204);
        String company = browser.postJson("/api/v1/companies", "{\"name\":\"" + companyName + "\",\"slug\":\"\","
                + "\"businessType\":\"SOFTWARE_AGENCY\",\"country\":\"IN\",\"timeZone\":\"Asia/Kolkata\",\"teamSize\":\"6-20\"}",
                201).getResponse().getContentAsString();
        String otpauthUri = JsonPath.read(browser.postJson("/api/v1/auth/totp/enrol", "{}", 200)
                .getResponse().getContentAsString(), "$.otpauthUri");
        browser.postJson("/api/v1/auth/totp/confirm", "{\"code\":\"" + TestAuthenticator.currentCode(otpauthUri) + "\"}", 200);
        return new Account(JsonPath.read(company, "$.slug"), email, otpauthUri);
    }

    /** Password, then the authenticator code: a fresh, signed-in browser (once per account and minute). */
    Browser signIn(Account account) throws Exception {
        Browser browser = new Browser(mockMvc);
        String started = browser.postJson("/api/v1/auth/login", loginBody(account.slug(), account.email(), PASSWORD), 200)
                .getResponse().getContentAsString();
        String ticket = JsonPath.read(started, "$.ticket");
        // The set-up used this step's code; the server accepts the next one (and never the same one twice).
        browser.postJson("/api/v1/auth/login/mfa", "{\"ticket\":\"" + ticket + "\",\"totp\":\""
                + TestAuthenticator.codeAt(account.otpauthUri(), 1) + "\"}", 204);
        return browser;
    }

    static String loginBody(String slug, String email, String password) {
        return "{\"slug\":\"" + slug + "\",\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }
}
