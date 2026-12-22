package com.securedev.backend.toolchain;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Toolchain store (L1) settings, from {@code securedev.toolchain.*} in application.properties.
 *
 * @param storeRootDirectory    one subfolder per CPU architecture ("linux-arm64", "linux-amd64"), then
 *                              "&lt;tool&gt;/&lt;exact version&gt;"; mounted read-only into workspace containers
 * @param installerImage        image of the short-lived mise installer container (securedev-base + curl,
 *                              used for nothing else)
 * @param approvedVersions      admin-approved versions per tool, e.g. node → [18, 20, 22, 24]; owners pick from these.
 *                              "22" allows any 22.x.y; "stable" (rust) means the newest stable release
 * @param cleanupAge            a version no project has confirmed and nobody used for this long is deleted
 * @param maxConcurrentInstalls installer containers running at the same time
 * @param installQueueCapacity  waiting installs; beyond this an install fails fast
 * @param installTimeout        one mise run longer than this is stopped and marked FAILED
 * @param proposeOnConnect      read mise.toml/.tool-versions when a project is connected (clones the mirror)
 */
@ConfigurationProperties(prefix = "securedev.toolchain")
public record ToolchainProperties(
        @DefaultValue("toolchain-store") String storeRootDirectory,
        @DefaultValue("securedev-installer:1") String installerImage,
        Map<String, List<String>> approvedVersions,
        @DefaultValue("30d") Duration cleanupAge,
        @DefaultValue("2") int maxConcurrentInstalls,
        @DefaultValue("20") int installQueueCapacity,
        @DefaultValue("20m") Duration installTimeout,
        @DefaultValue("true") boolean proposeOnConnect
) {

    public ToolchainProperties {
        approvedVersions = approvedVersions == null ? Map.of() : Map.copyOf(approvedVersions);
    }
}
