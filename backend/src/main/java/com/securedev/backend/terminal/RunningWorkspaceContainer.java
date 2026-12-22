package com.securedev.backend.terminal;

/**
 * Result of "ensure running". INTERNAL: the container id never leaves the server.
 */
public record RunningWorkspaceContainer(String workspaceId, String containerId, Long sharedProjectId) {
}
