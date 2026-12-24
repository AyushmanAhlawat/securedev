package com.securedev.backend.auth;

import com.securedev.backend.config.TooManyRequestsException;
import com.securedev.backend.sharedstate.SharedStateStore;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Feature O2: fixed one-minute windows per key ("login-ip:…", "login-company:…", "forgot-ip:…"). J3: counted in the
 * shared store (atomic, with the window as TTL), so every backend instance and a restart keep counting. Over the
 * limit: 429 with Retry-After.
 */
@Component
public class AuthRateLimiter {

    static final String TOO_MANY_MESSAGE = "Too many attempts. Please wait a minute and try again.";
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final String KEY_PREFIX = "rate:";

    private final SharedStateStore sharedStateStore;

    public AuthRateLimiter(SharedStateStore sharedStateStore) {
        this.sharedStateStore = sharedStateStore;
    }

    public void acquire(String key, int limitPerMinute) {
        SharedStateStore.WindowCount window = sharedStateStore.increment(KEY_PREFIX + key, WINDOW);
        if (window.count() > limitPerMinute) {
            throw new TooManyRequestsException(TOO_MANY_MESSAGE, window.remaining());
        }
    }
}
