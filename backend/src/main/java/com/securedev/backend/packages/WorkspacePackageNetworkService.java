package com.securedev.backend.packages;

import java.util.Optional;
import java.util.function.BiPredicate;

/**
 * One internal network per workspace: its container and the package gateway (DNS name "packages"), nothing
 * else. Workspace containers never share a network and have no route anywhere but the gateway.
 */
public interface WorkspacePackageNetworkService {

    /**
     * Creates the workspace's network (if needed) and connects the running gateway to it as "packages".
     * If the gateway is down, the network is still created; the gateway joins it when it (re)starts.
     *
     * @return the network name, or empty when package proxies are disabled (the container then gets no network)
     * @throws com.securedev.backend.runtime.WorkspaceContainerRuntimeException on a Docker failure
     */
    Optional<String> prepareWorkspaceNetwork(String workspaceId);

    /** Removes the workspace's network (disconnecting the gateway first). No-op if it is gone. */
    void removeWorkspaceNetwork(String workspaceId);

    /**
     * Removes workspace networks (role "workspace" only) whose workspace no longer exists. Never touches any
     * other network.
     *
     * @return how many were removed
     */
    int removeOrphanWorkspaceNetworks(BiPredicate<Long, String> workspaceExists);
}
