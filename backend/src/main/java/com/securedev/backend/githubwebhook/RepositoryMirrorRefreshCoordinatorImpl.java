package com.securedev.backend.githubwebhook;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

@Component
public class RepositoryMirrorRefreshCoordinatorImpl implements RepositoryMirrorRefreshCoordinator {

    private static final Logger LOGGER = LoggerFactory.getLogger(RepositoryMirrorRefreshCoordinatorImpl.class);

    /** Guards both collections; held only for map updates, never while git runs. */
    private final Object refreshStateMonitor = new Object();
    private final Set<Long> projectsWithRunningRefresh = new HashSet<>();
    private final Map<Long, Runnable> queuedRefreshByProject = new HashMap<>();

    @Override
    public MirrorRefreshRequestOutcome requestRefresh(Long sharedProjectId, Runnable mirrorRefresh) {
        synchronized (refreshStateMonitor) {
            if (projectsWithRunningRefresh.contains(sharedProjectId)) {
                // Keep only the newest: one fetch after the running one covers every push so far.
                Runnable replacedRefresh = queuedRefreshByProject.put(sharedProjectId, mirrorRefresh);
                return replacedRefresh == null ? MirrorRefreshRequestOutcome.QUEUED : MirrorRefreshRequestOutcome.COALESCED;
            }
            projectsWithRunningRefresh.add(sharedProjectId);
        }
        runRefreshAndQueuedOnes(sharedProjectId, mirrorRefresh);
        return MirrorRefreshRequestOutcome.RAN;
    }

    private void runRefreshAndQueuedOnes(Long sharedProjectId, Runnable ownMirrorRefresh) {
        RuntimeException ownRefreshFailure = null;
        boolean refreshStateReleased = false;
        try {
            Runnable nextMirrorRefresh = ownMirrorRefresh;
            while (nextMirrorRefresh != null) {
                try {
                    nextMirrorRefresh.run();
                } catch (RuntimeException refreshFailure) {
                    if (nextMirrorRefresh == ownMirrorRefresh) {
                        ownRefreshFailure = refreshFailure;
                    } else {
                        LOGGER.warn("Queued mirror refresh for project {} failed: {}", sharedProjectId,
                                refreshFailure.getClass().getSimpleName());
                    }
                }
                synchronized (refreshStateMonitor) {
                    nextMirrorRefresh = queuedRefreshByProject.remove(sharedProjectId);
                    if (nextMirrorRefresh == null) {
                        projectsWithRunningRefresh.remove(sharedProjectId);
                        refreshStateReleased = true;
                    }
                }
            }
        } finally {
            if (!refreshStateReleased) { // an Error escaped: never leave the project stuck as "running"
                synchronized (refreshStateMonitor) {
                    projectsWithRunningRefresh.remove(sharedProjectId);
                    queuedRefreshByProject.remove(sharedProjectId);
                }
            }
        }
        if (ownRefreshFailure != null) {
            throw ownRefreshFailure;
        }
    }
}
