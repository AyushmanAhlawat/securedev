package com.securedev.backend.runtime;

/**
 * A managed service container of a workspace (this installation only).
 *
 * @param networkContainerId the workspace container whose network it shares
 * @param fingerprint        what it was created from
 * @param exitCode           the exit code when it stopped (null while running or unknown)
 */
public record WorkspaceServiceContainerSummary(String containerId, String workspaceId, String alias,
                                               String networkContainerId, String fingerprint, boolean running,
                                               Integer exitCode) {

    public WorkspaceServiceContainerSummary(String containerId, String workspaceId, String alias,
                                            String networkContainerId, String fingerprint, boolean running) {
        this(containerId, workspaceId, alias, networkContainerId, fingerprint, running, null);
    }
}
