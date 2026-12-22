package com.securedev.backend.preview;

/** The preview gateway could not be started or changed. The message is fixed and path-free. */
public class PreviewGatewayUnavailableException extends RuntimeException {

    /** True when the workspace container has no workspace network (so nothing can ever reach it). */
    private final boolean noWorkspaceNetwork;

    public PreviewGatewayUnavailableException(String safeMessage, boolean noWorkspaceNetwork) {
        super(safeMessage);
        this.noWorkspaceNetwork = noWorkspaceNetwork;
    }

    public boolean noWorkspaceNetwork() {
        return noWorkspaceNetwork;
    }
}
