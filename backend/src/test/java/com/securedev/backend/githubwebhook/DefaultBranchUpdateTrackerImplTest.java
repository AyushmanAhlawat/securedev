package com.securedev.backend.githubwebhook;

import com.securedev.backend.git.RepositoryMirrorService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Feature K (C): pending updates are taken once their commit is in the mirror, and expire after an hour. */
class DefaultBranchUpdateTrackerImplTest {

    private final RepositoryMirrorService repositoryMirrorService = mock(RepositoryMirrorService.class);
    private final MovableClock clock = new MovableClock(Instant.parse("2026-12-19T12:00:00Z"));
    private final DefaultBranchUpdateTracker defaultBranchUpdateTracker =
            new DefaultBranchUpdateTrackerImpl(repositoryMirrorService, new com.securedev.backend.sharedstate.InMemorySharedStateStore(clock));

    private static DefaultBranchUpdatedEvent update(Long sharedProjectId, char afterDigit, String deliveryId) {
        return new DefaultBranchUpdatedEvent(sharedProjectId, "a".repeat(40), String.valueOf(afterDigit).repeat(40),
                deliveryId, "main");
    }

    @Test
    void takesOnlyUpdatesWhoseCommitIsInTheMirrorAndOnlyOnce() {
        defaultBranchUpdateTracker.rememberPendingUpdate(update(1L, 'b', "d1"));
        defaultBranchUpdateTracker.rememberPendingUpdate(update(1L, 'c', "d2"));
        defaultBranchUpdateTracker.rememberPendingUpdate(update(2L, 'b', "d3"));
        when(repositoryMirrorService.containsCommit(1L, "b".repeat(40))).thenReturn(true);

        assertEquals(List.of(update(1L, 'b', "d1")), defaultBranchUpdateTracker.takeUpdatesNowInMirror(1L));
        assertTrue(defaultBranchUpdateTracker.takeUpdatesNowInMirror(1L).isEmpty(), "taken once; d2 still waits");

        when(repositoryMirrorService.containsCommit(1L, "c".repeat(40))).thenReturn(true);
        assertEquals(List.of(update(1L, 'c', "d2")), defaultBranchUpdateTracker.takeUpdatesNowInMirror(1L));
    }

    @Test
    void updatesExpireAfterAnHourAndForgetDropsAProject() {
        when(repositoryMirrorService.containsCommit(anyLong(), anyString())).thenReturn(true);
        defaultBranchUpdateTracker.rememberPendingUpdate(update(1L, 'b', "old"));
        clock.advance(Duration.ofMinutes(61));
        defaultBranchUpdateTracker.rememberPendingUpdate(update(1L, 'c', "new"));
        assertEquals(List.of(update(1L, 'c', "new")), defaultBranchUpdateTracker.takeUpdatesNowInMirror(1L));

        defaultBranchUpdateTracker.rememberPendingUpdate(update(3L, 'd', "x"));
        defaultBranchUpdateTracker.forgetPendingUpdates(3L);
        assertTrue(defaultBranchUpdateTracker.takeUpdatesNowInMirror(3L).isEmpty());
    }

    private static final class MovableClock extends Clock {

        private Instant currentInstant;

        MovableClock(Instant startInstant) {
            this.currentInstant = startInstant;
        }

        void advance(Duration duration) {
            currentInstant = currentInstant.plus(duration);
        }

        @Override
        public Instant instant() {
            return currentInstant;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
