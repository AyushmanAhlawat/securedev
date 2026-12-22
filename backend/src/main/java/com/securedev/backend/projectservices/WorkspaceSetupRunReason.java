package com.securedev.backend.projectservices;

/** Feature C2: why a setup run started. Stored as VARCHAR. */
public enum WorkspaceSetupRunReason {
    /** The first run of a newly confirmed version (after the owner's confirmation). */
    CONFIRMATION,
    /** "Run setup again", requested by the workspace's user. */
    USER_REQUEST
}
