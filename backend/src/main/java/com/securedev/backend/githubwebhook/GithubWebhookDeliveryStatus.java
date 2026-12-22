package com.securedev.backend.githubwebhook;

/** Stored as text in the DB, so never rename existing values. */
public enum GithubWebhookDeliveryStatus {
    /** Saved, waiting for the background worker. */
    RECEIVED,
    /** The worker did its job (e.g. refreshed the mirror, disabled projects). */
    PROCESSED,
    /** Nothing to do (unknown project, unhandled event, ...). */
    IGNORED,
    /** The worker could not finish; GitHub's "Redeliver" can retry with a new delivery. */
    FAILED
}
