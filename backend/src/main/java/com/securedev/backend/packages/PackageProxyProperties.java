package com.securedev.backend.packages;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Package gateway and npm cache settings (Feature I2), from {@code securedev.packages.*}.
 *
 * @param enabled                      false = no proxies are started (tests without Docker)
 * @param gatewayImage                 nginx gateway image (pinned base, see docker/package-gateway)
 * @param npmProxyImage                Verdaccio image (pinned base, see docker/npm-proxy)
 * @param storageRootDirectory         the ONLY host folder the proxies may write: "gateway" (crates cache + access
 *                                     log) and "npm" (Verdaccio storage) are created inside it
 * @param gatewayCpuLimit              CPUs for the gateway (1.0 = one core)
 * @param gatewayMemoryBytes           gateway memory; swap disabled
 * @param npmProxyCpuLimit             CPUs for Verdaccio
 * @param npmProxyMemoryBytes          Verdaccio memory; swap disabled
 * @param pidsLimit                    max processes per proxy container
 * @param requestsPerSecond            per source address (one workspace); above it (plus the burst) → 429
 * @param requestBurst                 requests a source may send at once above the rate before 429; generous,
 *                                     because npm/pnpm send hundreds of requests in parallel
 * @param connectionsPerSource         open connections per source address (above pnpm's and npm's socket pools)
 * @param cratesCacheMaxSize           nginx size for the crates cache, e.g. "20g"
 * @param mavenCacheMaxSize            T-G1: nginx size for the Maven Central cache, e.g. "20g"
 * @param requestLogRetention          workspace package request rows older than this are deleted (owner view)
 * @param healthCheckInterval          how often the proxies are checked (and restarted if unhealthy)
 */
@ConfigurationProperties(prefix = "securedev.packages")
public record PackageProxyProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("securedev-package-gateway:1") String gatewayImage,
        @DefaultValue("securedev-npm-proxy:1") String npmProxyImage,
        @DefaultValue("package-store") String storageRootDirectory,
        @DefaultValue("1.0") double gatewayCpuLimit,
        @DefaultValue("268435456") long gatewayMemoryBytes,
        @DefaultValue("1.0") double npmProxyCpuLimit,
        @DefaultValue("1073741824") long npmProxyMemoryBytes,
        @DefaultValue("256") long pidsLimit,
        @DefaultValue("50") int requestsPerSecond,
        @DefaultValue("300") int requestBurst,
        @DefaultValue("128") int connectionsPerSource,
        @DefaultValue("20g") String cratesCacheMaxSize,
        @DefaultValue("20g") String mavenCacheMaxSize,
        @DefaultValue("30d") Duration requestLogRetention,
        @DefaultValue("30s") Duration healthCheckInterval
) {
}
