package com.securedev.backend.runtime;

/**
 * The ONE place that decides how a project service container is locked down (Feature I3): non-root, all
 * capabilities dropped, no-new-privileges, read-only root, CPU/memory/process limits, only its private data folder
 * writable (plus tmpfs), an optional init file READ-ONLY, and the workspace container's network namespace (never
 * its own network, ports, devices, host paths or the Docker socket).
 */
public interface ServiceContainerSpecFactory {

    /**
     * @throws WorkspaceContainerSpecRefusedException on a bad id, alias, image, user, env name, path or limit
     *         (the message has no paths or values)
     */
    ServiceContainerSpec createServiceContainerSpec(ServiceContainerRequest serviceContainerRequest);
}
