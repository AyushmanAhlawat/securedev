package com.securedev.backend.runtime;

import java.nio.file.Path;

/**
 * One bind mount. hostPath is INTERNAL: toString leaves it out so it never reaches a log.
 *
 * @param hostPath      real path on the server, already checked by the spec factory
 * @param containerPath where it appears inside the container, e.g. "/workspace"
 */
public record WorkspaceContainerMount(Path hostPath, String containerPath, boolean readOnly) {

    @Override
    public String toString() {
        return containerPath + (readOnly ? " (ro)" : " (rw)");
    }
}
