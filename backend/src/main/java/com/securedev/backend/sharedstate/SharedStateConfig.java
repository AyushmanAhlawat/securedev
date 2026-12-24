package com.securedev.backend.sharedstate;

import com.securedev.backend.runtime.RuntimeInstanceProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;


/** J3: the shared store (Redis, or memory in unit tests). */
@Configuration
public class SharedStateConfig {

    @Bean
    public SharedStateStore sharedStateStore(SharedStateProperties sharedStateProperties,
                                             ObjectProvider<StringRedisTemplate> redis,
                                             RuntimeInstanceProperties runtimeInstanceProperties) {
        return sharedStateProperties.redis()
                ? new RedisSharedStateStore(redis.getObject(), runtimeInstanceProperties.id())
                : new InMemorySharedStateStore();
    }
}
