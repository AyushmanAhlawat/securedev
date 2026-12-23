package com.securedev.backend.github;

import com.securedev.backend.github.dto.GithubUserProfile;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import com.securedev.backend.githubapp.GithubAppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClientResponseException;

@Service
public class GithubOAuthServiceImpl implements GithubOAuthService {

    private static final Logger LOGGER = LoggerFactory.getLogger(GithubOAuthServiceImpl.class);
    private static final java.util.regex.Pattern ERROR_CATEGORY = java.util.regex.Pattern.compile("[a-z_]{1,64}");

    /** Identity only: no repo access through the user's OAuth token. */
    private static final String GITHUB_OAUTH_SCOPE = "read:user";

    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;
    private final RestClient restClient;
    private final GithubClient githubClient;
    private final GithubAppProperties githubAppProperties;

    public GithubOAuthServiceImpl(@Value("${github.client-id}") String clientId,
                                  @Value("${github.client-secret}") String clientSecret,
                                  @Value("${github.redirect-uri}") String redirectUri,
                                  RestClient.Builder restClientBuilder,
                                  GithubClient githubClient,
                                  GithubAppProperties githubAppProperties) {
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.redirectUri = redirectUri;
        this.restClient = restClientBuilder.build();
        this.githubClient = githubClient;
        this.githubAppProperties = githubAppProperties;
    }

    @Override
    public String getAuthorizationUrl() {

        return "https://github.com/login/oauth/authorize"
                + "?client_id=" + clientId
                + "&redirect_uri=" + redirectUri
                + "&scope=" + GITHUB_OAUTH_SCOPE;
    }

    @Override
    public GithubUserProfile fetchSignedInUserProfile(String authorizationCode) {
        // Local variable only: the token is never stored in a field, session, DB or log.
        String oauthAccessToken = exchangeCodeForToken(authorizationCode);
        GithubUserProfile githubUserProfile = githubClient.getAuthenticatedUserProfile(oauthAccessToken);
        if (githubUserProfile == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub did not return a user profile");
        }
        return githubUserProfile;
    }

    @Override
    public String getAppAuthorizationUrl(String state) {
        return "https://github.com/login/oauth/authorize?client_id=" + encode(githubAppProperties.clientId())
                + "&redirect_uri=" + encode(redirectUri) + "&state=" + encode(state);
    }

    @Override
    public GithubUserAccessToken exchangeAppCode(String authorizationCode) {
        return new GithubUserAccessToken(exchangeCodeForToken(authorizationCode, githubAppProperties.clientId(),
                githubAppProperties.clientSecret(), "GitHub App"));
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Legacy sign-in (until O3): the separate OAuth App. */
    private String exchangeCodeForToken(String authorizationCode) {
        return exchangeCodeForToken(authorizationCode, clientId, clientSecret, "legacy sign-in");
    }

    /**
     * Code → user token with the given OAuth client. On failure only GitHub's error category is logged (e.g.
     * bad_verification_code, incorrect_client_credentials, redirect_uri_mismatch, or an HTTP status): never the code,
     * the token or the client secret.
     */
    private String exchangeCodeForToken(String authorizationCode, String oauthClientId, String oauthClientSecret,
                                        String client) {
        if (authorizationCode == null || authorizationCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "GitHub authorization code is missing");
        }
        Map<String, Object> response;
        try {
            response = restClient.post()
                    .uri("https://github.com/login/oauth/access_token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "client_id", oauthClientId,
                            "client_secret", oauthClientSecret,
                            "code", authorizationCode,
                            "redirect_uri", redirectUri))
                    .retrieve()
                    .body(Map.class);
        } catch (RestClientResponseException httpFailure) {
            String category = "HTTP " + httpFailure.getStatusCode().value();
            LOGGER.warn("GitHub code exchange ({}) failed: {}", client, category);
            throw new GithubCodeExchangeException(category);
        }
        Object token = response == null ? null : response.get("access_token");
        if (!(token instanceof String tokenValue) || tokenValue.isBlank()) {
            String category = errorCategoryOf(response);
            LOGGER.warn("GitHub code exchange ({}) failed: {}", client, category);
            throw new GithubCodeExchangeException(category);
        }
        return tokenValue;
    }

    /** GitHub's "error" field when it is a plain code (lower-case letters and _), else "unknown". */
    static String errorCategoryOf(Map<String, Object> response) {
        Object error = response == null ? null : response.get("error");
        return error instanceof String code && ERROR_CATEGORY.matcher(code).matches() ? code : "unknown";
    }
}
