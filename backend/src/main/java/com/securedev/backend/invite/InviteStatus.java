package com.securedev.backend.invite;

/** Feature O3: stored states; "expired" is derived (PENDING past expires_at). */
public enum InviteStatus {
    PENDING,
    ACCEPTED,
    REVOKED
}
