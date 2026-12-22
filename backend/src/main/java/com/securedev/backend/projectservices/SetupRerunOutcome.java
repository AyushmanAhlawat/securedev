package com.securedev.backend.projectservices;

/** Feature C2: what a "run setup again" request led to. */
public enum SetupRerunOutcome {
    STARTED,
    /** Nothing confirmed, or the confirmed version has no setup commands. */
    NO_SETUP,
    /** A run of this workspace is in progress. */
    ALREADY_RUNNING,
    /** Too many setups are running on this server right now. */
    QUEUE_FULL
}
