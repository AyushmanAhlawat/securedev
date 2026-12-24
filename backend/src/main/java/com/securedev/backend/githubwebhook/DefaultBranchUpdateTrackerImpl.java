package com.securedev.backend.githubwebhook;

import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.sharedstate.SharedStateStore;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * J3: each pending update is its own key in the shared store ("dbu:&lt;project&gt;:&lt;n&gt;", TTL one hour) with a
 * per-project sequence ("dbu-seq:&lt;project&gt;"); only the newest 100 are looked at. Taking one is a GETDEL, so of
 * several instances refreshing the same mirror exactly one publishes it, and a restart forgets nothing.
 */
@Component
public class DefaultBranchUpdateTrackerImpl implements DefaultBranchUpdateTracker {

    private static final Duration PENDING_UPDATE_LIFETIME = Duration.ofHours(1);
    private static final int MAX_PENDING_UPDATES_PER_PROJECT = 100;

    private final RepositoryMirrorService repositoryMirrorService;
    private final SharedStateStore sharedStateStore;

    public DefaultBranchUpdateTrackerImpl(RepositoryMirrorService repositoryMirrorService, SharedStateStore sharedStateStore) {
        this.repositoryMirrorService = repositoryMirrorService;
        this.sharedStateStore = sharedStateStore;
    }

    @Override
    public void rememberPendingUpdate(DefaultBranchUpdatedEvent pendingUpdate) {
        long slot = sharedStateStore.incrementAndExtend("dbu-seq:" + pendingUpdate.sharedProjectId(), PENDING_UPDATE_LIFETIME);
        sharedStateStore.put("dbu:" + pendingUpdate.sharedProjectId() + ":" + slot, String.join("|",
                pendingUpdate.beforeSha(), pendingUpdate.afterSha(), pendingUpdate.deliveryId(),
                pendingUpdate.defaultBranchName()), PENDING_UPDATE_LIFETIME);
    }

    /** Oldest first; git runs before each take, and only the instance whose GETDEL succeeds keeps the update. */
    @Override
    public List<DefaultBranchUpdatedEvent> takeUpdatesNowInMirror(Long sharedProjectId) {
        List<DefaultBranchUpdatedEvent> updatesInMirror = new ArrayList<>();
        for (long slot : slotsOf(sharedProjectId)) {
            String key = "dbu:" + sharedProjectId + ":" + slot;
            Optional<DefaultBranchUpdatedEvent> candidate = sharedStateStore.get(key).map(stored -> parse(sharedProjectId, stored));
            if (candidate.isPresent() && repositoryMirrorService.containsCommit(sharedProjectId, candidate.get().afterSha())
                    && sharedStateStore.take(key).isPresent()) {
                updatesInMirror.add(candidate.get());
            }
        }
        return updatesInMirror;
    }

    @Override
    public void forgetPendingUpdates(Long sharedProjectId) {
        for (long slot : slotsOf(sharedProjectId)) {
            sharedStateStore.delete("dbu:" + sharedProjectId + ":" + slot);
        }
    }

    private List<Long> slotsOf(Long sharedProjectId) {
        long newest = sharedStateStore.get("dbu-seq:" + sharedProjectId).map(Long::parseLong).orElse(0L);
        List<Long> slots = new ArrayList<>();
        for (long slot = Math.max(1, newest - MAX_PENDING_UPDATES_PER_PROJECT + 1); slot <= newest; slot++) {
            slots.add(slot);
        }
        return slots;
    }

    /** before|after|delivery|branch (the branch name last: it may contain "|"). */
    private static DefaultBranchUpdatedEvent parse(Long sharedProjectId, String stored) {
        String[] fields = stored.split("\\|", 4);
        return new DefaultBranchUpdatedEvent(sharedProjectId, fields[0], fields[1], fields[2], fields[3]);
    }
}
