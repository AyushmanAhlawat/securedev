package com.securedev.backend.terminal;

/**
 * Feature I4: a workspace's container is about to stop, be removed or be replaced (new address, env or image).
 * Published synchronously BEFORE the container (and its network) go, so what depends on it (open previews, the
 * preview gateway's attachment to the workspace network) is released first.
 *
 * @param safeReason fixed text, e.g. "workspace stopped"
 */
public record WorkspaceContainerEndedEvent(String workspaceId, String safeReason) {
}
