package com.securedev.backend.notification;

/** Stored as text (VARCHAR): never rename values. */
public enum ProjectNotificationType {
    /** The project's default branch got new commits (from a push webhook). */
    MAIN_UPDATED,
    /** The owner posted a message to everyone in the project. */
    ANNOUNCEMENT
}
