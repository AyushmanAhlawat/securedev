package com.securedev.backend.preview;

import java.util.Map;
import java.util.Optional;

/** Which ports listen inside a workspace's running container (read-only; never starts it). */
public interface PreviewPortProbe {

    /** @return port → loopback only; empty if the container is not running or could not be read */
    Optional<Map<Integer, Boolean>> listeningPorts(String workspaceId);
}
