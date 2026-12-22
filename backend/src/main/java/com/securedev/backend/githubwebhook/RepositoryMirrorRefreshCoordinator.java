package com.securedev.backend.githubwebhook;

/**
 * Coalesces mirror refreshes per project: at most one running and one queued. Ten pushes in a row
 * cause at most two fetches, and a fetch that starts after the last push always sees it.
 */
public interface RepositoryMirrorRefreshCoordinator {

    /**
     * Runs the refresh now, or queues it if one is already running for this project.
     * When it runs here, any refresh queued meanwhile also runs here before returning.
     *
     * @throws RuntimeException whatever THIS caller's own refresh threw (queued refreshes' failures are only logged)
     */
    MirrorRefreshRequestOutcome requestRefresh(Long sharedProjectId, Runnable mirrorRefresh);
}
