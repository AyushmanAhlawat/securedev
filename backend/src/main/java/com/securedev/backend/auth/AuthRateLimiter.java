package com.securedev.backend.auth;

import com.securedev.backend.config.TooManyRequestsException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Feature O2: fixed one-minute windows per key ("login-ip:…", "login-company:…", "forgot-ip:…"), in memory per
 * server (→ shared store in J). Over the limit: 429 with Retry-After.
 */
@Component
public class AuthRateLimiter {

    static final String TOO_MANY_MESSAGE = "Too many attempts. Please wait a minute and try again.";
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int MAX_TRACKED_KEYS = 50_000;

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;

    public AuthRateLimiter() {
        this(Clock.systemUTC());
    }

    AuthRateLimiter(Clock clock) {
        this.clock = clock;
    }

    public void acquire(String key, int limitPerMinute) {
        Instant now = clock.instant();
        if (windows.size() > MAX_TRACKED_KEYS) {
            windows.values().removeIf(window -> window.start.plus(WINDOW).isBefore(now));
        }
        Window window = windows.compute(key, (ignored, current) ->
                current == null || current.start.plus(WINDOW).isBefore(now) ? new Window(now, 1)
                        : new Window(current.start, current.count + 1));
        if (window.count > limitPerMinute) {
            throw new TooManyRequestsException(TOO_MANY_MESSAGE, Duration.between(now, window.start.plus(WINDOW)));
        }
    }

    private record Window(Instant start, int count) {
    }
}
