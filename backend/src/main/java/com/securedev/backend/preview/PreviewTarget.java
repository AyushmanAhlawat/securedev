package com.securedev.backend.preview;

/**
 * Exactly what the preview gateway may reach for one open preview: the workspace container's address on its own
 * workspace network, and the preview's port. INTERNAL: never leaves the server.
 */
public record PreviewTarget(String previewId, String workspaceId, String containerId, String address, int port) {

    public String hostAndPort() {
        return address + ":" + port;
    }

    @Override
    public String toString() {
        return "PreviewTarget[" + workspaceId + ", port " + port + "]";
    }
}
