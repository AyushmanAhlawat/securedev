package com.securedev.backend.git;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Performance settings for git work, from {@code securedev.git.*} in application.properties.
 *
 * @param mirrorRootDirectory                 folder holding one bare mirror per project, e.g. "git-mirrors"
 * @param mirrorRefreshInterval               a mirror older than this is fetched again before use
 * @param maxConcurrentWorkspacePreparations  background workers preparing workspaces at the same time
 * @param workspacePreparationQueueCapacity   waiting preparations; beyond this a workspace becomes FAILED
 * @param workspaceStoreRootDirectory         folder holding each workspace's git data ("&lt;workspaceId&gt;.git"),
 *                                            kept OUTSIDE the work trees users browse
 * @param workspaceRootDirectory              folder holding the work trees (one per workspace)
 */
@ConfigurationProperties(prefix = "securedev.git")
public record GitPerformanceProperties(
        String mirrorRootDirectory,
        Duration mirrorRefreshInterval,
        int maxConcurrentWorkspacePreparations,
        int workspacePreparationQueueCapacity,
        @DefaultValue("git-workspace-stores") String workspaceStoreRootDirectory,
        @DefaultValue("workspaces") String workspaceRootDirectory
) {
}
