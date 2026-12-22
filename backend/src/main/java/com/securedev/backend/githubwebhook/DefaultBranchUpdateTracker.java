package com.securedev.backend.githubwebhook;

import java.util.List;

/**
 * Default-branch pushes waiting for a mirror refresh. Refreshes of one project are coalesced (a queued refresh
 * may replace an earlier one), so each delivery is remembered here and published by WHICHEVER refresh first
 * brings its commit into the mirror.
 */
public interface DefaultBranchUpdateTracker {

    void rememberPendingUpdate(DefaultBranchUpdatedEvent pendingUpdate);

    /**
     * Removes and returns the project's pending updates whose afterSha the mirror now contains. Updates older
     * than an hour are dropped (a commit that never arrives must not stay forever).
     */
    List<DefaultBranchUpdatedEvent> takeUpdatesNowInMirror(Long sharedProjectId);

    /** No mirror (nobody opened a workspace yet): nothing to compare against, so the project's updates go. */
    void forgetPendingUpdates(Long sharedProjectId);
}
