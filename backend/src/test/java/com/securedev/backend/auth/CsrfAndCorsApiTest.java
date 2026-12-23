package com.securedev.backend.auth;

import com.securedev.backend.githubwebhook.GithubWebhookController;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature O2: CSRF is on for every write (XSRF-TOKEN cookie echoed as X-XSRF-TOKEN; only the signed webhook is
 * exempt), refusals use the one error format, and CORS answers only the configured frontend origin. This test's
 * MockMvc has no default token (unlike the other tests).
 */
@SpringBootTest
class CsrfAndCorsApiTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @BeforeEach
    void mockMvcWithoutDefaultToken() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
    }

    @Test
    void aWriteWithoutTheTokenIsRefusedWithTheUsualErrorBody() throws Exception {
        for (String path : new String[] {"/api/v1/auth/login", "/api/v1/projects", "/api/v1/workspaces",
                "/api/v1/auth/logout"}) {
            mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.status").value(403))
                    .andExpect(jsonPath("$.message").value(SecurityConfigMessages.CSRF_REFUSED))
                    .andExpect(jsonPath("$.path").value(path));
        }
    }

    @Test
    void theCookieTokenEchoedInTheHeaderIsAccepted() throws Exception {
        MvcResult first = mockMvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isNoContent()).andReturn();
        Cookie xsrfCookie = first.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(xsrfCookie, "the SPA gets its token cookie");
        mockMvc.perform(post("/api/v1/auth/login").cookie(xsrfCookie).header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"slug\":\"nope\",\"email\":\"a@example.com\",\"password\":\"whatever-it-is\"}"))
                .andExpect(status().isUnauthorized()); // past CSRF: the sign-in itself answers
        mockMvc.perform(post("/api/v1/auth/login").cookie(xsrfCookie).header("X-XSRF-TOKEN", "forged")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void theSignedWebhookNeedsNoCsrfToken() throws Exception {
        // Refused by its signature check (401), not by CSRF (403).
        mockMvc.perform(post(GithubWebhookController.GITHUB_WEBHOOK_PATH).contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "push").header("X-GitHub-Delivery", "d-csrf-check").content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void corsAnswersOnlyTheFrontendOrigin() throws Exception {
        mockMvc.perform(options("/api/v1/auth/login").header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
        mockMvc.perform(options("/api/v1/auth/login").header(HttpHeaders.ORIGIN, "https://evil.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void thereIsNoDefaultSpringUserOrLoginPage() throws Exception {
        mockMvc.perform(get("/login")).andExpect(status().isUnauthorized()); // no login page: nothing outside /api
        mockMvc.perform(get("/api/v1/users/me").with(request -> {
            request.addHeader(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNzd29yZA=="); // user:password
            return request;
        })).andExpect(status().isUnauthorized());
    }

    /** The message the security config writes (kept here so the test reads plainly). */
    static final class SecurityConfigMessages {
        static final String CSRF_REFUSED = "This request is missing a valid CSRF token. Reload the page and try again.";
    }
}
