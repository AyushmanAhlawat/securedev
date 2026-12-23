package com.securedev.backend.github;

import com.securedev.backend.github.dto.GithubUserProfile;

/**
 * GitHub OAuth sign-in, used for IDENTITY only (scope read:user).
 * The OAuth access token is never stored: repo access uses the GitHub App instead.
 */
public interface GithubOAuthService {

    /**
     * Feature O4: the GitHub App's authorize page (its own client id, our callback, this state). It always redirects
     * back, at once when the user already authorized the App.
     */
    String getAppAuthorizationUrl(String state);

    /**
     * Feature O4: the callback code → a GitHub App user access token (the App's own client).
     *
     * @throws GithubCodeExchangeException with GitHub's error category if GitHub refuses
     */
    GithubUserAccessToken exchangeAppCode(String authorizationCode);

    /** The GitHub page the browser is sent to for sign-in. */
    String getAuthorizationUrl();

    /**
     * Exchanges the callback code for a token, uses it once to read the user's profile, then discards it.
     *
     * @throws org.springframework.web.server.ResponseStatusException 400 if the code is missing;
     *         502 if GitHub does not return a token or a profile
     */
    GithubUserProfile fetchSignedInUserProfile(String authorizationCode);
}
