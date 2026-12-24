package com.securedev.backend.sharedstate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** J3: the same contract in one process (unit tests); expired entries are dropped when touched or every 1000 writes. */
public class InMemorySharedStateStore implements SharedStateStore {

    private record Entry(String value, Instant expiresAt) {
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final Clock clock;
    private int writes;

    public InMemorySharedStateStore() {
        this(Clock.systemUTC());
    }

    public InMemorySharedStateStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public WindowCount increment(String key, Duration window) {
        Instant now = clock.instant();
        Entry entry = entries.compute(key, (ignored, current) -> live(current, now)
                ? new Entry(String.valueOf(Long.parseLong(current.value()) + 1), current.expiresAt())
                : new Entry("1", now.plus(window)));
        sweep(now);
        return new WindowCount(Long.parseLong(entry.value()), Duration.between(now, entry.expiresAt()));
    }

    @Override
    public long incrementAndExtend(String key, Duration timeToLive) {
        Instant now = clock.instant();
        Entry entry = entries.compute(key, (ignored, current) -> new Entry(
                String.valueOf(live(current, now) ? Long.parseLong(current.value()) + 1 : 1), now.plus(timeToLive)));
        sweep(now);
        return Long.parseLong(entry.value());
    }

    @Override
    public void put(String key, String value, Duration timeToLive) {
        Instant now = clock.instant();
        entries.put(key, new Entry(value, now.plus(timeToLive)));
        sweep(now);
    }

    @Override
    public boolean putIfAbsent(String key, String value, Duration timeToLive) {
        Instant now = clock.instant();
        boolean[] stored = {false};
        entries.compute(key, (ignored, current) -> {
            if (live(current, now)) {
                return current;
            }
            stored[0] = true;
            return new Entry(value, now.plus(timeToLive));
        });
        return stored[0];
    }

    @Override
    public Optional<String> get(String key) {
        Entry entry = entries.get(key);
        return live(entry, clock.instant()) ? Optional.of(entry.value()) : Optional.empty();
    }

    @Override
    public Optional<String> take(String key) {
        Entry entry = entries.remove(key);
        return live(entry, clock.instant()) ? Optional.of(entry.value()) : Optional.empty();
    }

    @Override
    public void delete(String key) {
        entries.remove(key);
    }

    @Override
    public Optional<Duration> timeToLive(String key) {
        Instant now = clock.instant();
        Entry entry = entries.get(key);
        return live(entry, now) ? Optional.of(Duration.between(now, entry.expiresAt())) : Optional.empty();
    }

    private static boolean live(Entry entry, Instant now) {
        return entry != null && now.isBefore(entry.expiresAt());
    }

    private void sweep(Instant now) {
        if (++writes % 1000 == 0) {
            entries.values().removeIf(entry -> !live(entry, now));
        }
    }
}
