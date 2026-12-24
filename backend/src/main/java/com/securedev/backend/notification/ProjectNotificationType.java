package com.securedev.backend.notification;

/** Stored as text (VARCHAR): never rename values. */
public enum ProjectNotificationType {
    /** The project's default branch got new commits (from a push webhook). */
    MAIN_UPDATED
    // ANNOUNCEMENT moved to Feature M's project-channel messages (V13 migrated and removed those rows).
}
