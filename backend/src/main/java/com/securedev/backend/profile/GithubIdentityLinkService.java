package com.securedev.backend.profile;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Settings → Profile: link the member's own GitHub identity through GitHub's authorize page. Identity only: the
 * user token is used once to read who they are and then dropped; it never signs anyone in (O3-B2).
 */
public interface GithubIdentityLinkService {

    /** @return GitHub's authorize page for this member and sign-in session */
    String start(HttpServletRequest request);

    /** @return true when GitHub's callback carries a link state (not a Connect GitHub one) */
    boolean isLinkState(String state);

    /** @return where the GitHub window goes next: the profile page with a result code only */
    String complete(String state, String authorizationCode, String githubError, HttpServletRequest request);

    /** Removes the member's GitHub identity; needs a current authenticator code. */
    void unlink(String authenticatorCode);
}
