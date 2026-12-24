package com.securedev.backend.disk;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

import java.time.Duration;

/**
 * J5.1: disk limits ({@code securedev.disk.*}), measured by a periodic scan (du). Over the limit, SecureDev refuses
 * what it controls (saving and creating files, setup re-runs, starting a service); a hard cap for writes from the
 * terminal needs filesystem quotas on the server (docs/deploy-checklist.md).
 *
 * @param workspaceLimit   work tree + its cache folder, per workspace
 * @param serviceDataLimit one service's data folder (e.g. a workspace's mongo)
 * @param warnPercent      an alert to the workspace's user at this share of a limit
 * @param scanInterval     how often sizes are measured
 */
@ConfigurationProperties(prefix = "securedev.disk")
public record DiskLimitProperties(
        @DefaultValue("10GB") DataSize workspaceLimit,
        @DefaultValue("2GB") DataSize serviceDataLimit,
        @DefaultValue("80") int warnPercent,
        @DefaultValue("10m") Duration scanInterval
) {

    public DiskLimitProperties {
        if (warnPercent < 1 || warnPercent > 99) {
            throw new IllegalArgumentException("securedev.disk.warn-percent: 1-99");
        }
    }
}
