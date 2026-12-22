package com.securedev.backend.preview;

import java.util.Optional;

/**
 * One-time open tickets and preview cookies. Only their SHA-256 is kept; both are bound to one {@link PreviewGrant}.
 */
public interface PreviewAccessStore {

    /** A 30 s single-use ticket. @throws org.springframework.web.server.ResponseStatusException 429 if too many */
    String issueTicket(PreviewGrant previewGrant);

    /** Single use: a second redeem of the same ticket is empty. */
    Optional<PreviewGrant> redeemTicket(String ticket);

    /** The preview cookie's value (8 h). @throws org.springframework.web.server.ResponseStatusException 429 if too many */
    String issueCookie(PreviewGrant previewGrant);

    Optional<PreviewCookie> findCookie(String cookieValue);

    /** Tickets and cookies of a closed preview stop working (404). */
    void revokePreview(String previewId);

    /** Cookies of the project's (now closed) previews answer 403 while preview stays off. */
    void markProjectTurnedOff(Long sharedProjectId);

    /** Preview is on again: those cookies are simply unknown (404); the member opens a new preview. */
    void forgetTurnedOffProject(Long sharedProjectId);

    /** @param turnedOff the preview was closed because the owner turned preview off */
    record PreviewCookie(PreviewGrant previewGrant, boolean turnedOff) {
    }
}
