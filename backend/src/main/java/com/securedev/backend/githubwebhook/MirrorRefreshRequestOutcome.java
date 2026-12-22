package com.securedev.backend.githubwebhook;

/** What happened to one request to refresh a project's mirror. */
public enum MirrorRefreshRequestOutcome {
    /** This caller ran the refresh (and any refresh queued while it ran). */
    RAN,
    /** A refresh was running: this one waits as the single queued refresh. */
    QUEUED,
    /** A refresh was running AND one was queued: this one replaced the queued one (same fetch covers both). */
    COALESCED
}
