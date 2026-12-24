package com.securedev.backend.message;

/** Feature M: who a message goes to. */
public enum MessageAudience {
    /** Every member (needs messages.broadcast). */
    COMPANY,
    /** A project's members (its channel). */
    PROJECT,
    /** Specific members of the same company (direct). */
    USERS
}
