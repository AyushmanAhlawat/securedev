package com.securedev.backend.github;

import com.securedev.backend.github.dto.GithubUserProfile;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@Service
public class GithubOAuthServiceImpl implements GithubOAuthService {

    /** Identity only: no repo access through the user's OAuth token. */
    private static final String GITHUB_OAUTH_SCOPE = "read:user";

    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;
    private final RestClient restClient;
    private final GithubClient githubClient;

    public GithubOAuthServiceImpl(@Value("${github.client-id}") String clientId,
                                  @Value("${github.client-secret}") String clientSecret,
                                  @Value("${github.redirect-uri}") String redirectUri,
                                  RestClient.Builder restClientBuilder,
                                  GithubClient githubClient) {
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.redirectUri = redirectUri;
        this.restClient = restClientBuilder.build();
        this.githubClient = githubClient;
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

    private String exchangeCodeForToken(String authorizationCode) {

        if (authorizationCode == null || authorizationCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "GitHub authorization code is missing");
        }

        Map<String, Object> response =
                restClient.post()
                        .uri(
                                "https://github.com/login/oauth/access_token"
                        )
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .body(
                                Map.of(
                                        "client_id", clientId,
                                        "client_secret", clientSecret,
                                        "code", authorizationCode,
                                        "redirect_uri", redirectUri
                                )
                        )
                        .retrieve()
                        .body(Map.class);

        Object token = (response == null) ? null : response.get("access_token");

        if (!(token instanceof String tokenValue)
                || tokenValue.isBlank()) {

            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "GitHub sign-in failed");
        }

        return tokenValue;
    }
}
