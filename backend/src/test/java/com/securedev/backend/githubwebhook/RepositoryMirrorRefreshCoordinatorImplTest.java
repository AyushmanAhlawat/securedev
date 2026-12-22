package com.securedev.backend.githubwebhook;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RepositoryMirrorRefreshCoordinatorImplTest {

    private final RepositoryMirrorRefreshCoordinator repositoryMirrorRefreshCoordinator =
            new RepositoryMirrorRefreshCoordinatorImpl();

    /** Push 1 runs; pushes 2 and 3 arrive meanwhile → one queued refresh (the newest), 2 fetches in total. */
    @Test
    void atMostOneRunningAndOneQueuedRefreshPerProject() throws Exception {
        List<String> ranRefreshes = new CopyOnWriteArrayList<>();
        CountDownLatch firstRefreshStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstRefresh = new CountDownLatch(1);
        AtomicReference<MirrorRefreshRequestOutcome> firstOutcome = new AtomicReference<>();

        Thread firstPushWorker = Thread.ofVirtual().start(() -> firstOutcome.set(
                repositoryMirrorRefreshCoordinator.requestRefresh(1L, () -> {
                    ranRefreshes.add("push-1");
                    firstRefreshStarted.countDown();
                    awaitQuietly(releaseFirstRefresh);
                })));
        assertTrue(firstRefreshStarted.await(10, TimeUnit.SECONDS));

        assertEquals(MirrorRefreshRequestOutcome.QUEUED,
                repositoryMirrorRefreshCoordinator.requestRefresh(1L, () -> ranRefreshes.add("push-2")));
        assertEquals(MirrorRefreshRequestOutcome.COALESCED,
                repositoryMirrorRefreshCoordinator.requestRefresh(1L, () -> ranRefreshes.add("push-3")));
        // Another project is independent.
        assertEquals(MirrorRefreshRequestOutcome.RAN,
                repositoryMirrorRefreshCoordinator.requestRefresh(2L, () -> ranRefreshes.add("other-project")));

        releaseFirstRefresh.countDown();
        firstPushWorker.join(TimeUnit.SECONDS.toMillis(10));

        assertEquals(MirrorRefreshRequestOutcome.RAN, firstOutcome.get());
        assertEquals(List.of("push-1", "other-project", "push-3"), ranRefreshes);
        // Idle again: the next push runs straight away.
        assertEquals(MirrorRefreshRequestOutcome.RAN,
                repositoryMirrorRefreshCoordinator.requestRefresh(1L, () -> ranRefreshes.add("push-4")));
    }

    @Test
    void ownFailureIsRethrownAndProjectIsNotLeftRunning() {
        assertThrows(IllegalStateException.class, () -> repositoryMirrorRefreshCoordinator.requestRefresh(1L, () -> {
            throw new IllegalStateException("git fetch failed");
        }));
        assertEquals(MirrorRefreshRequestOutcome.RAN, repositoryMirrorRefreshCoordinator.requestRefresh(1L, () -> { }));
    }

    private static void awaitQuietly(CountDownLatch countDownLatch) {
        try {
            countDownLatch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException interruptedException) {
            Thread.currentThread().interrupt();
        }
    }
}
