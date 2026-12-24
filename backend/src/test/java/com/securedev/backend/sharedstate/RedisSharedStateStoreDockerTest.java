package com.securedev.backend.sharedstate;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** J3: the store's contract on a real Redis: prefixes, a TTL on every key, atomic counters, single-use takes. */
@EnabledIf("com.securedev.backend.sharedstate.ScratchRedis#imageAvailable")
class RedisSharedStateStoreDockerTest {

    private static ScratchRedis redis;
    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate template;
    private static SharedStateStore store;
    private static final String INSTANCE = "itest-" + UUID.randomUUID().toString().substring(0, 6);

    @BeforeAll
    static void redis() throws InterruptedException {
        redis = ScratchRedis.start();
        factory = redis.connectionFactory();
        template = new StringRedisTemplate(factory);
        store = new RedisSharedStateStore(template, INSTANCE);
    }

    @AfterAll
    static void remove() {
        if (factory != null) {
            factory.destroy();
        }
        if (redis != null) {
            redis.close();
        }
    }

    @Test
    void everyKeyIsPrefixedAndExpires() {
        store.put("a", "1", Duration.ofSeconds(30));
        store.putIfAbsent("b", "1", Duration.ofSeconds(30));
        store.increment("c", Duration.ofMinutes(1));
        store.incrementAndExtend("d", Duration.ofMinutes(1));
        List<String> keys = new ArrayList<>();
        try (var cursor = template.scan(org.springframework.data.redis.core.ScanOptions.scanOptions().match("*").count(1000).build())) {
            cursor.forEachRemaining(keys::add); // KEYS is refused by the ACL (@dangerous), as in production
        }
        for (String key : keys) {
            assertTrue(key.startsWith("sd:" + INSTANCE + ":"), key);
            assertTrue(template.getExpire(key) > 0, "a TTL on " + key);
        }
        assertEquals(4, keys.stream().filter(key -> key.matches("sd:" + INSTANCE + ":[abcd]")).count());
        assertThrows(IllegalArgumentException.class, () -> store.put("e", "1", Duration.ZERO), "never without a TTL");
    }

    @Test
    void aWindowCountsAtomicallyAndKeepsItsStart() throws Exception {
        String key = "rate:" + UUID.randomUUID();
        List<Callable<Long>> hits = new ArrayList<>();
        for (int index = 0; index < 50; index++) {
            hits.add(() -> store.increment(key, Duration.ofMinutes(1)).count());
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Long> counts = new ArrayList<>();
            for (Future<Long> hit : pool.invokeAll(hits)) {
                counts.add(hit.get());
            }
            assertEquals(50, counts.stream().distinct().count(), "every hit got its own count");
        } finally {
            pool.shutdown();
        }
        SharedStateStore.WindowCount next = store.increment(key, Duration.ofMinutes(1));
        assertEquals(51, next.count());
        assertTrue(next.remaining().compareTo(Duration.ofSeconds(50)) > 0 && next.remaining().compareTo(Duration.ofMinutes(1)) <= 0);
    }

    @Test
    void aTakeSucceedsForExactlyOneOfManyParallelCallers() throws Exception {
        String key = "ticket:" + UUID.randomUUID();
        store.put(key, "grant", Duration.ofSeconds(30));
        List<Callable<Optional<String>>> takers = new ArrayList<>();
        for (int index = 0; index < 20; index++) {
            takers.add(() -> store.take(key));
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            int winners = 0;
            for (Future<Optional<String>> taker : pool.invokeAll(takers)) {
                winners += taker.get().isPresent() ? 1 : 0;
            }
            assertEquals(1, winners);
        } finally {
            pool.shutdown();
        }
        assertFalse(store.get(key).isPresent());
        assertTrue(store.putIfAbsent("once:" + key, "1", Duration.ofSeconds(5)));
        assertFalse(store.putIfAbsent("once:" + key, "2", Duration.ofSeconds(5)));
        assertEquals(Optional.of("1"), store.get("once:" + key));
    }
}
