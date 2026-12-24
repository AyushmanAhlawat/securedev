package com.securedev.backend.sharedstate;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * J3 ({@code securedev.state.*}): {@code redis} (default; the Redis connection is {@code spring.data.redis.*}) or
 * {@code memory} (one process only, lost on restart: unit tests). Production refuses {@code memory}.
 */
@ConfigurationProperties(prefix = "securedev.state")
public record SharedStateProperties(@DefaultValue("redis") String store) {

    public SharedStateProperties {
        if (!"redis".equals(store) && !"memory".equals(store)) {
            throw new IllegalArgumentException("securedev.state.store must be redis or memory");
        }
    }

    public boolean redis() {
        return "redis".equals(store);
    }
}
