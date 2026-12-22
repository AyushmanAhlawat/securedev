package com.securedev.backend.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Turns on @Scheduled jobs (idle reaper, toolchain cleaner, package proxies' health and request log, ...).
 * Off in tests (securedev.scheduling.enabled=false): a test context must never reap or touch anything on its own.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "securedev.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
