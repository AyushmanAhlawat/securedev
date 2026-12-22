package com.securedev.backend.file;

import com.securedev.backend.config.TooManyRequestsException;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Feature C2: 20 writes/s with a burst of 100, per user; Retry-After until the next token. */
class WorkspaceFileWriteLimiterImplTest {

    private final AtomicLong nanos = new AtomicLong(1_000_000_000L);
    private final WorkspaceFileWriteLimiterImpl writeLimiter = new WorkspaceFileWriteLimiterImpl(20, 100, nanos::get);

    @Test
    void aBurstOf100ThenTwentyPerSecond() {
        for (int write = 0; write < 100; write++) {
            writeLimiter.recordFileWrite(7L);
        }
        TooManyRequestsException limited = assertThrows(TooManyRequestsException.class, () -> writeLimiter.recordFileWrite(7L));
        assertEquals(1, limited.retryAfterSeconds(), "1/20 s rounds up to 1 s");
        assertDoesNotThrow(() -> writeLimiter.recordFileWrite(8L), "another user has their own budget");
        nanos.addAndGet(1_000_000_000L);
        for (int write = 0; write < 20; write++) {
            writeLimiter.recordFileWrite(7L);
        }
        assertThrows(TooManyRequestsException.class, () -> writeLimiter.recordFileWrite(7L));
    }

    @Test
    void zeroDisablesIt() {
        WorkspaceFileWriteLimiterImpl disabled = new WorkspaceFileWriteLimiterImpl(0, 0, nanos::get);
        for (int write = 0; write < 1000; write++) {
            disabled.recordFileWrite(7L);
        }
    }
}
