package com.securedev.backend.sharedstate;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.BackendApplication;
import com.securedev.backend.auth.AuthRateLimiter;
import com.securedev.backend.auth.TestAuthenticator;
import com.securedev.backend.config.TooManyRequestsException;
import com.securedev.backend.email.TestEmailSender;
import jakarta.servlet.Filter;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * J3, the restart test: a backend signs a user up and in (sessions in Redis, the SDSESSION cookie), starts a sign-in
 * (MFA ticket) and counts a rate limit; it is stopped; a NEW backend on the same Redis and database accepts the
 * session cookie, completes the started sign-in exactly once, and keeps counting the limit.
 */
@EnabledIf("com.securedev.backend.sharedstate.BackendRestartRedisDockerTest#redisAndMysqlAvailable")
class BackendRestartRedisDockerTest {

    private static final Pattern SIX_DIGITS = Pattern.compile("\\b(\\d{6})\\b");
    private static final String PASSWORD = "a long and unusual passphrase";
    private static final String INSTANCE = "itest-" + UUID.randomUUID().toString().substring(0, 6);

    private static ScratchRedis redis;
    /** MySQL, not H2: an in-memory H2 breaks its CHECK constraints once the first backend's connections close. */
    private static com.securedev.backend.deploy.ScratchMysql mysql;

    static boolean redisAndMysqlAvailable() {
        return ScratchRedis.imageAvailable() && com.securedev.backend.deploy.ScratchMysql.imageAvailable();
    }

    @BeforeAll
    static void redisAndMysql() throws Exception {
        redis = ScratchRedis.start();
        mysql = com.securedev.backend.deploy.ScratchMysql.start("secureDev");
    }

    @AfterAll
    static void remove() {
        if (redis != null) {
            redis.close();
        }
        if (mysql != null) {
            mysql.close();
        }
    }

    @Test
    void sessionsTicketsAndLimitsSurviveARestart() throws Exception {
        String email = "owner-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        Cookie session;
        String otpauthUri;
        String pendingTicket;
        try (ConfigurableApplicationContext first = backend()) {
            Browser browser = new Browser(first);
            browser.send(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(
                    "{\"name\":\"Owner\",\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"), 201);
            String code = first.getBean(TestEmailSender.class).latest(email, "Your SecureDev code", SIX_DIGITS).orElseThrow();
            browser.send(post("/api/v1/auth/verify-email").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"code\":\"" + code + "\"}"), 204);
            String company = browser.send(post("/api/v1/companies").contentType(MediaType.APPLICATION_JSON).content(
                    "{\"name\":\"Restart Ltd\",\"slug\":\"\",\"businessType\":\"SOFTWARE_AGENCY\",\"country\":\"IN\","
                            + "\"timeZone\":\"Asia/Kolkata\",\"teamSize\":\"6-20\"}"), 201).getResponse().getContentAsString();
            otpauthUri = JsonPath.read(browser.send(post("/api/v1/auth/totp/enrol").contentType(MediaType.APPLICATION_JSON)
                    .content("{}"), 200).getResponse().getContentAsString(), "$.otpauthUri");
            browser.send(post("/api/v1/auth/totp/confirm").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"code\":\"" + TestAuthenticator.currentCode(otpauthUri) + "\"}"), 200);
            browser.send(get("/api/v1/users/me"), 200);
            session = browser.session;
            assertNotNull(session, "Spring Session set SDSESSION");
            assertEquals("SDSESSION", session.getName());

            // A second browser starts a sign-in (password ok), the second factor follows after the restart.
            Browser second = new Browser(first);
            pendingTicket = JsonPath.read(second.send(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"slug\":\"" + JsonPath.read(company, "$.slug") + "\",\"email\":\"" + email
                            + "\",\"password\":\"" + PASSWORD + "\"}"), 200).getResponse().getContentAsString(), "$.ticket");

            AuthRateLimiter limiter = first.getBean(AuthRateLimiter.class);
            limiter.acquire("itest-restart", 3);
            limiter.acquire("itest-restart", 3);
        }

        try (ConfigurableApplicationContext restarted = backend()) {
            Browser browser = new Browser(restarted);
            browser.session = session;
            browser.send(get("/api/v1/users/me"), 200); // still signed in

            Browser second = new Browser(restarted);
            second.send(post("/api/v1/auth/login/mfa").contentType(MediaType.APPLICATION_JSON).content("{\"ticket\":\""
                    + pendingTicket + "\",\"totp\":\"" + TestAuthenticator.codeAt(otpauthUri, 1) + "\"}"), 204);
            new Browser(restarted).send(post("/api/v1/auth/login/mfa").contentType(MediaType.APPLICATION_JSON).content(
                    "{\"ticket\":\"" + pendingTicket + "\",\"totp\":\"" + TestAuthenticator.codeAt(otpauthUri, 1) + "\"}"), 401);

            AuthRateLimiter limiter = restarted.getBean(AuthRateLimiter.class);
            limiter.acquire("itest-restart", 3);
            assertThrows(TooManyRequestsException.class, () -> limiter.acquire("itest-restart", 3), "the count went on");

            browser.send(post("/api/v1/auth/logout"), 204);
            browser.send(get("/api/v1/users/me"), 401);
        }
    }

    /** A full backend on the scratch Redis and the scratch MySQL (both outlive one backend). */
    private static ConfigurableApplicationContext backend() {
        // Command-line arguments: they win over the test application.properties (store=memory).
        return new SpringApplicationBuilder(BackendApplication.class).run(
                "--server.port=0", "--securedev.preview.listener-port=0",
                "--securedev.state.store=redis", "--securedev.instance.id=" + INSTANCE,
                "--spring.data.redis.host=127.0.0.1", "--spring.data.redis.port=" + redis.port(),
                "--spring.data.redis.username=securedev", "--spring.data.redis.password=" + redis.password(),
                "--spring.datasource.url=" + mysql.url("secureDev"), "--spring.datasource.username=root",
                "--spring.datasource.password=" + mysql.rootPassword());
    }

    /** Carries the SDSESSION cookie like a browser (Spring Session's filter in front, as in the real server). */
    private static final class Browser {
        private final MockMvc mockMvc;
        private Cookie session;

        Browser(ConfigurableApplicationContext context) {
            mockMvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
                    .addFilters(context.getBean("springSessionRepositoryFilter", Filter.class))
                    .apply(springSecurity()).build();
        }

        MvcResult send(MockHttpServletRequestBuilder request, int expectedStatus) throws Exception {
            if (session != null) {
                request.cookie(session);
            }
            MvcResult result = mockMvc.perform(request.with(csrf())).andReturn();
            assertEquals(expectedStatus, result.getResponse().getStatus(), result.getResponse().getContentAsString());
            Cookie updated = result.getResponse().getCookie("SDSESSION");
            if (updated != null) {
                session = updated.getMaxAge() == 0 ? null : updated;
            }
            return result;
        }
    }
}
