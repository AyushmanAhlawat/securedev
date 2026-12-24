package com.securedev.backend.sharedstate;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/** J3: the store on Redis; keys are prefixed, values are plain strings, every write sets a TTL. */
public class RedisSharedStateStore implements SharedStateStore {

    /** INCR, and PEXPIRE on the first hit, in one step: a window can never lose its TTL. */
    private static final RedisScript<List> INCREMENT = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            local remaining = redis.call('PTTL', KEYS[1])
            if remaining < 0 then redis.call('PEXPIRE', KEYS[1], ARGV[1]); remaining = tonumber(ARGV[1]) end
            return {count, remaining}
            """, List.class);

    private static final RedisScript<Long> INCREMENT_AND_EXTEND = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            redis.call('PEXPIRE', KEYS[1], ARGV[1])
            return count
            """, Long.class);

    private final StringRedisTemplate redis;
    private final String prefix;

    public RedisSharedStateStore(StringRedisTemplate redis, String instanceId) {
        this.redis = redis;
        this.prefix = "sd:" + instanceId + ":";
    }

    @Override
    public WindowCount increment(String key, Duration window) {
        List<?> result = redis.execute(INCREMENT, List.of(prefix + key), String.valueOf(window.toMillis()));
        return new WindowCount(((Number) result.get(0)).longValue(), Duration.ofMillis(((Number) result.get(1)).longValue()));
    }

    @Override
    public long incrementAndExtend(String key, Duration timeToLive) {
        return redis.execute(INCREMENT_AND_EXTEND, List.of(prefix + key), String.valueOf(requirePositive(timeToLive).toMillis()));
    }

    @Override
    public void put(String key, String value, Duration timeToLive) {
        redis.opsForValue().set(prefix + key, value, requirePositive(timeToLive));
    }

    @Override
    public boolean putIfAbsent(String key, String value, Duration timeToLive) {
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(prefix + key, value, requirePositive(timeToLive)));
    }

    @Override
    public Optional<String> get(String key) {
        return Optional.ofNullable(redis.opsForValue().get(prefix + key));
    }

    @Override
    public Optional<String> take(String key) {
        return Optional.ofNullable(redis.opsForValue().getAndDelete(prefix + key));
    }

    @Override
    public void delete(String key) {
        redis.delete(prefix + key);
    }

    @Override
    public Optional<Duration> timeToLive(String key) {
        Long millis = redis.getExpire(prefix + key, java.util.concurrent.TimeUnit.MILLISECONDS);
        return millis == null || millis < 0 ? Optional.empty() : Optional.of(Duration.ofMillis(millis));
    }

    private static Duration requirePositive(Duration timeToLive) {
        if (timeToLive.isNegative() || timeToLive.isZero()) {
            throw new IllegalArgumentException("every key needs a positive TTL");
        }
        return timeToLive;
    }
}
