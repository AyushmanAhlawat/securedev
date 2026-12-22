package com.securedev.backend.packages.dto;

import java.time.Instant;

/**
 * One package a workspace downloaded through the gateway (owner view).
 *
 * @param githubLogin the workspace's user
 * @param ecosystem   NPM or CRATES
 */
public record PackageRequestResponse(
        String workspaceId,
        String githubLogin,
        String ecosystem,
        String packageName,
        String packageVersion,
        long requestCount,
        Instant firstSeenAt,
        Instant lastSeenAt
) {
}
