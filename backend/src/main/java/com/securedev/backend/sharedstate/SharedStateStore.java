package com.securedev.backend.sharedstate;

import java.time.Duration;
import java.util.Optional;

/**
 * J3: short-lived state shared by every backend instance and kept across restarts (Redis in production and local
 * development; in memory in unit tests). Every key gets the prefix {@code sd:<instance id>:} and a TTL; nothing here is
 * the only copy of durable data (losing it means: sign in again, limits start over, open a terminal/preview again).
 */
public interface SharedStateStore {

    /** A fixed window: the count after this hit, and how long the window still runs. */
    record WindowCount(long count, Duration remaining) {
    }

    /** Atomic: +1; the first hit starts the window ({@code window} = its TTL). */
    WindowCount increment(String key, Duration window);

    /** Atomic: +1, and the TTL starts again ({@code timeToLive} from now): a sequence that lives while it is used. */
    long incrementAndExtend(String key, Duration timeToLive);

    void put(String key, String value, Duration timeToLive);

    /** Atomic set-if-absent with a TTL; false when the key exists. */
    boolean putIfAbsent(String key, String value, Duration timeToLive);

    Optional<String> get(String key);

    /** Atomic read-and-delete (GETDEL): exactly one caller gets a value, so a ticket is used once. */
    Optional<String> take(String key);

    void delete(String key);

    /** The key's remaining lifetime; empty when it does not exist. */
    Optional<Duration> timeToLive(String key);
}
