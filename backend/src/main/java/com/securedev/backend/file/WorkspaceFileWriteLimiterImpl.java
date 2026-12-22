package com.securedev.backend.file;

import com.securedev.backend.config.TooManyRequestsException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Token bucket per user: {@code burst} writes at once, refilled at {@code writesPerSecond}. In memory, per server
 * instance (like the read limits). 0 disables it.
 */
@Component
public class WorkspaceFileWriteLimiterImpl implements WorkspaceFileWriteLimiter {

    static final String TOO_MANY_WRITES_MESSAGE = "Too many file changes at once. Please wait a moment.";

    private final int writesPerSecond;
    private final int burst;
    private final LongSupplier nanoClock;
    private final Map<Long, Bucket> bucketsByUser = new ConcurrentHashMap<>();

    @Autowired
    public WorkspaceFileWriteLimiterImpl(@Value("${securedev.files.writes-per-second:20}") int writesPerSecond,
                                         @Value("${securedev.files.write-burst:100}") int burst) {
        this(writesPerSecond, burst, System::nanoTime);
    }

    WorkspaceFileWriteLimiterImpl(int writesPerSecond, int burst, LongSupplier nanoClock) {
        this.writesPerSecond = writesPerSecond;
        this.burst = burst;
        this.nanoClock = nanoClock;
    }

    @Override
    public void recordFileWrite(Long userAccountId) {
        if (writesPerSecond <= 0 || burst <= 0 || userAccountId == null) {
            return;
        }
        double missing = bucketsByUser.computeIfAbsent(userAccountId, ignored -> new Bucket(burst, nanoClock.getAsLong()))
                .take(writesPerSecond, burst, nanoClock.getAsLong());
        if (missing > 0) {
            throw new TooManyRequestsException(TOO_MANY_WRITES_MESSAGE,
                    Duration.ofMillis((long) Math.ceil(missing / writesPerSecond * 1000)));
        }
    }

    private static final class Bucket {
        private double tokens;
        private long lastRefillNanos;

        Bucket(int burst, long nowNanos) {
            this.tokens = burst;
            this.lastRefillNanos = nowNanos;
        }

        /** @return 0 if a token was taken, otherwise how many tokens are missing for one */
        synchronized double take(int perSecond, int burst, long nowNanos) {
            tokens = Math.min(burst, tokens + (nowNanos - lastRefillNanos) / 1e9 * perSecond);
            lastRefillNanos = nowNanos;
            if (tokens >= 1) {
                tokens -= 1;
                return 0;
            }
            return 1 - tokens;
        }
    }
}
