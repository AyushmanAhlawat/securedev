package com.securedev.backend.preview;

import java.util.Optional;

/**
 * The preview gateway (decision 5): a locked-down nginx published on 127.0.0.1, attached on demand to the networks
 * of workspaces with open previews, that forwards only for the backend (per-start key) and only to EXACTLY the
 * allowed targets.
 */
public interface PreviewGateway {

    boolean enabled();

    /**
     * Allows exactly the workspace container's address on its workspace network + {@code port}; joins that network
     * if needed; returns once the gateway applies it.
     *
     * @throws PreviewGatewayUnavailableException if Docker or the gateway refuse, or the container has no network
     */
    PreviewTarget openTarget(String previewId, String workspaceId, String containerId, int port);

    /** Removes the target; the gateway leaves the workspace's network when it was its last one. Never throws. */
    void closeTarget(String previewId);

    /** The running gateway, if any (empty when disabled or not started). */
    Optional<PreviewGatewayEndpoint> endpoint();

    /** The gateway stopped answering: start it again with the current targets (no-op if it is running). */
    void restartIfGone();
}
