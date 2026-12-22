package com.securedev.backend.notification;

import com.securedev.backend.githubwebhook.DefaultBranchUpdatedEvent;

/** Turns a default-branch push into ONE MAIN_UPDATED notification per (project, new commit). */
public interface DefaultBranchUpdateNotifier {

    /**
     * Counts commits and changed files from the mirror and stores the notification (changed paths server-side
     * only). A second call for the same commit (redelivery, second refresh) creates nothing. Never throws:
     * git failures are logged without paths and the notification is stored with unknown counts.
     *
     * @return true if a notification was created
     */
    boolean notifyDefaultBranchUpdated(DefaultBranchUpdatedEvent defaultBranchUpdatedEvent);
}
