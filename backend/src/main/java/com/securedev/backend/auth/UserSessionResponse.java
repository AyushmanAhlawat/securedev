package com.securedev.backend.auth;

import java.time.Instant;

/** One of my sessions ("current" = this browser). No ids of other users, no addresses. */
public record UserSessionResponse(String sessionId, String signInMethod, String userAgent, Instant createdAt,
                                  Instant lastSeenAt, boolean current) {
}
