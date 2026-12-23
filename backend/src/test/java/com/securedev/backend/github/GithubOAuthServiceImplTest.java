package com.securedev.backend.github;

import com.securedev.backend.github.dto.GithubUserProfile;
import com.securedev.backend.githubapp.GithubAppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Feature O4: the install proof and the existing-installation path use the GitHub App's OWN OAuth client; the legacy
 * sign-in keeps its separate OAuth App. Failed exchanges log only GitHub's error category.
 */
@ExtendWith(OutputCaptureExtension.class)
class GithubOAuthServiceImplTest {

    private static final String TOKEN_URL = "https://github.com/login/oauth/access_token";
    private static final String CODE = "one-time-code-value";

    private MockRestServiceServer github;
    private GithubClient githubClient;
    private GithubOAuthServiceImpl service;

    @BeforeEach
    void wire() {
        RestClient.Builder builder = RestClient.builder();
        github = MockRestServiceServer.bindTo(builder).build();
        githubClient = mock(GithubClient.class);
        service = new GithubOAuthServiceImpl("Ov-legacy-client", "legacy-secret-value", "http://localhost:8080/cb",
                builder, githubClient,
                new GithubAppProperties(1L, "/tmp/key.pem", "securedev", "Iv-app-client", "app-secret-value"));
    }

    @Test
    void theGithubAppsOwnClientAuthorizesAndExchangesTheCode() {
        github.expect(requestTo(TOKEN_URL)).andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.client_id").value("Iv-app-client"))
                .andExpect(jsonPath("$.client_secret").value("app-secret-value"))
                .andExpect(jsonPath("$.code").value(CODE))
                .andRespond(withSuccess("{\"access_token\":\"ghu_userToken\"}", MediaType.APPLICATION_JSON));

        GithubUserAccessToken token = service.exchangeAppCode(CODE);
        assertEquals("ghu_userToken", token.value());
        assertFalse(token.toString().contains("ghu_userToken"));
        github.verify();
        assertEquals("https://github.com/login/oauth/authorize?client_id=Iv-app-client"
                + "&redirect_uri=http%3A%2F%2Flocalhost%3A8080%2Fcb&state=s", service.getAppAuthorizationUrl("s"));
    }

    @Test
    void theLegacySignInKeepsItsOwnOauthApp() {
        github.expect(requestTo(TOKEN_URL)).andExpect(jsonPath("$.client_id").value("Ov-legacy-client"))
                .andRespond(withSuccess("{\"access_token\":\"gho_legacy\"}", MediaType.APPLICATION_JSON));
        when(githubClient.getAuthenticatedUserProfile("gho_legacy")).thenReturn(new GithubUserProfile(1L, "a", "A"));
        service.fetchSignedInUserProfile(CODE);
        github.verify();
    }

    @Test
    void aRefusedExchangeLogsOnlyGithubsErrorCategory(CapturedOutput output) {
        github.expect(requestTo(TOKEN_URL)).andRespond(withSuccess(
                "{\"error\":\"incorrect_client_credentials\",\"error_description\":\"The client_id and/or secret are wrong\"}",
                MediaType.APPLICATION_JSON));
        GithubCodeExchangeException failure = assertThrows(GithubCodeExchangeException.class,
                () -> service.exchangeAppCode(CODE));
        assertEquals(HttpStatus.BAD_GATEWAY, failure.getStatusCode());
        assertEquals("incorrect_client_credentials", failure.category());
        assertTrue(output.getOut().contains("GitHub code exchange (GitHub App) failed: incorrect_client_credentials"));
        assertNoSecretsIn(output);
    }

    @Test
    void anOddErrorValueOrAnHttpFailureIsLoggedAsACategoryOnly(CapturedOutput output) {
        github.expect(requestTo(TOKEN_URL)).andRespond(withSuccess(
                "{\"error\":\"<b>" + CODE + "</b>\"}", MediaType.APPLICATION_JSON));
        assertEquals("unknown", assertThrows(GithubCodeExchangeException.class,
                () -> service.exchangeAppCode(CODE)).category());
        assertTrue(output.getOut().contains("GitHub code exchange (GitHub App) failed: unknown"));

        github.reset();
        github.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        assertEquals("HTTP 401", assertThrows(GithubCodeExchangeException.class,
                () -> service.exchangeAppCode(CODE)).category());
        assertTrue(output.getOut().contains("GitHub code exchange (GitHub App) failed: HTTP 401"));
        assertNoSecretsIn(output);
    }

    private static void assertNoSecretsIn(CapturedOutput output) {
        for (String secret : new String[] {CODE, "app-secret-value", "legacy-secret-value", "ghu_"}) {
            assertFalse(output.getAll().contains(secret), "log must not contain a secret");
        }
    }
}
