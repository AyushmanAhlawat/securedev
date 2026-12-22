package com.securedev.backend.antileak;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Anti-leak limits, from {@code securedev.anti-leak.*} in application.properties. 0 disables a limit.
 *
 * @param readsPerMinute        file reads one user may make per minute (all projects); more → 429
 * @param bulkReadDistinctFiles distinct files one user may read within bulkReadWindow before
 *                              BULK_READ_SUSPECTED is recorded (an alert only, reads are not blocked)
 * @param bulkReadWindow        sliding window for the bulk-read alert
 * @param securityEventsPerMinute browser security-event reports one user may send per minute; more → 429
 */
@ConfigurationProperties(prefix = "securedev.anti-leak")
public record AntiLeakProperties(
        @DefaultValue("60") int readsPerMinute,
        @DefaultValue("200") int bulkReadDistinctFiles,
        @DefaultValue("10m") Duration bulkReadWindow,
        @DefaultValue("30") int securityEventsPerMinute
) {
}
