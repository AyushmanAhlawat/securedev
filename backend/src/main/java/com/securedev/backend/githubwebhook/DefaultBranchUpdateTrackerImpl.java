package com.securedev.backend.githubwebhook;

import com.securedev.backend.git.RepositoryMirrorService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class DefaultBranchUpdateTrackerImpl implements DefaultBranchUpdateTracker {

    private static final Duration PENDING_UPDATE_LIFETIME = Duration.ofHours(1);
    private static final int MAX_PENDING_UPDATES_PER_PROJECT = 100;

    private final RepositoryMirrorService repositoryMirrorService;
    private final Clock clock;
    /** Guarded by "this"; per project, oldest first. */
    private final Map<Long, List<PendingUpdate>> pendingUpdatesByProject = new LinkedHashMap<>();

    @Autowired
    public DefaultBranchUpdateTrackerImpl(RepositoryMirrorService repositoryMirrorService) {
        this(repositoryMirrorService, Clock.systemUTC());
    }

    DefaultBranchUpdateTrackerImpl(RepositoryMirrorService repositoryMirrorService, Clock clock) {
        this.repositoryMirrorService = repositoryMirrorService;
        this.clock = clock;
    }

    @Override
    public synchronized void rememberPendingUpdate(DefaultBranchUpdatedEvent pendingUpdate) {
        List<PendingUpdate> projectUpdates = pendingUpdatesByProject
                .computeIfAbsent(pendingUpdate.sharedProjectId(), projectId -> new ArrayList<>());
        if (projectUpdates.size() >= MAX_PENDING_UPDATES_PER_PROJECT) {
            projectUpdates.removeFirst();
        }
        projectUpdates.add(new PendingUpdate(pendingUpdate, clock.instant()));
    }

    /** git runs outside the lock: only the list handling is synchronized. */
    @Override
    public List<DefaultBranchUpdatedEvent> takeUpdatesNowInMirror(Long sharedProjectId) {
        List<PendingUpdate> candidates = snapshotWithoutExpired(sharedProjectId);
        List<DefaultBranchUpdatedEvent> updatesInMirror = new ArrayList<>();
        for (PendingUpdate candidate : candidates) {
            if (repositoryMirrorService.containsCommit(sharedProjectId, candidate.update().afterSha())) {
                updatesInMirror.add(candidate.update());
            }
        }
        removeTaken(sharedProjectId, updatesInMirror);
        return updatesInMirror;
    }

    @Override
    public synchronized void forgetPendingUpdates(Long sharedProjectId) {
        pendingUpdatesByProject.remove(sharedProjectId);
    }

    private synchronized List<PendingUpdate> snapshotWithoutExpired(Long sharedProjectId) {
        List<PendingUpdate> projectUpdates = pendingUpdatesByProject.get(sharedProjectId);
        if (projectUpdates == null) {
            return List.of();
        }
        Instant expiredBefore = clock.instant().minus(PENDING_UPDATE_LIFETIME);
        projectUpdates.removeIf(pendingUpdate -> pendingUpdate.rememberedAt().isBefore(expiredBefore));
        return List.copyOf(projectUpdates);
    }

    private synchronized void removeTaken(Long sharedProjectId, List<DefaultBranchUpdatedEvent> takenUpdates) {
        List<PendingUpdate> projectUpdates = pendingUpdatesByProject.get(sharedProjectId);
        if (projectUpdates == null) {
            return;
        }
        for (Iterator<PendingUpdate> iterator = projectUpdates.iterator(); iterator.hasNext(); ) {
            if (takenUpdates.contains(iterator.next().update())) {
                iterator.remove();
            }
        }
        if (projectUpdates.isEmpty()) {
            pendingUpdatesByProject.remove(sharedProjectId);
        }
    }

    private record PendingUpdate(DefaultBranchUpdatedEvent update, Instant rememberedAt) {
    }
}
