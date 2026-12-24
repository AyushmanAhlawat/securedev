package com.securedev.backend.testgate;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Feature T, from {@code securedev.tests.*}: limits of the pre-push test runs (the I3 setup limits' counterparts).
 *
 * @param maxCommands    commands in a test definition
 * @param defaultTimeout a definition without a time limit gets this one
 * @param maxTimeout     the longest time limit a definition may ask for
 * @param logMaxBytes    output kept per run (the rest is cut)
 * @param minInterval    between two runs started in one workspace
 * @param maxPerHour     runs started per workspace and hour
 * @param keptRuns       runs kept per workspace (older ones are deleted)
 */
@ConfigurationProperties(prefix = "securedev.tests")
public record TestGateProperties(
        @DefaultValue("10") int maxCommands,
        @DefaultValue("10m") Duration defaultTimeout,
        @DefaultValue("60m") Duration maxTimeout,
        @DefaultValue("262144") int logMaxBytes,
        @DefaultValue("10s") Duration minInterval,
        @DefaultValue("60") int maxPerHour,
        @DefaultValue("20") int keptRuns
) {
}
