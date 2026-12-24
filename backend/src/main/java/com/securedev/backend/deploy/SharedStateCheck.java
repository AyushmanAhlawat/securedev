package com.securedev.backend.deploy;

import com.securedev.backend.sharedstate.SharedStateProperties;
import com.securedev.backend.sharedstate.SharedStateStore;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/** J3: production keeps sessions, limits and tickets in Redis (with a password), and Redis answers. */
@Component
public class SharedStateCheck implements StartupCheck {

    static final String NAME = "shared-state";

    private final SharedStateProperties sharedStateProperties;
    private final SharedStateStore sharedStateStore;
    private final Environment environment;

    public SharedStateCheck(SharedStateProperties sharedStateProperties, SharedStateStore sharedStateStore,
                            Environment environment) {
        this.sharedStateProperties = sharedStateProperties;
        this.sharedStateStore = sharedStateStore;
        this.environment = environment;
    }

    @Override
    public int order() {
        return 80;
    }

    @Override
    public List<Result> run() {
        if (!sharedStateProperties.redis()) {
            return List.of(Result.fail(NAME, "securedev.state.store=memory: sessions and limits would be lost on restart"));
        }
        if (environment.getProperty("spring.data.redis.password", "").length() < 20) {
            return List.of(Result.fail(NAME, "set SECUREDEV_REDIS_PASSWORD (20+ characters)"));
        }
        try {
            sharedStateStore.put("startup-check", "1", Duration.ofSeconds(30));
            boolean answered = sharedStateStore.take("startup-check").isPresent();
            return List.of(answered ? Result.pass(NAME, "Redis answers") : Result.fail(NAME, "Redis lost a key at once"));
        } catch (RuntimeException unreachable) {
            return List.of(Result.fail(NAME, "Redis is not reachable (" + unreachable.getClass().getSimpleName() + ")"));
        }
    }
}
