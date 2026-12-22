package com.securedev.backend.runtime;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * A long-running SecureDev service container (e.g. the package gateway or the npm cache). The spec factory
 * turns it into a locked-down spec: non-root, read-only root, all capabilities dropped, limits, labels.
 *
 * @param role                 e.g. "package-gateway"; the container is named "securedev-&lt;role&gt;"
 * @param containerUser        "uid" or "uid:gid", never root
 * @param environment          "KEY=value" entries (never secrets: none of these containers hold any)
 * @param storageDirectoryPath the ONLY writable host folder; must be strictly inside storageRootDirectory
 * @param storageContainerPath where it is mounted, e.g. "/verdaccio/storage"
 * @param networkName          the network it is created on (more can be connected later)
 * @param networkAliases       DNS names on that network, e.g. "verdaccio"
 * @param sysctls              allow-listed only (unprivileged low ports for a non-root web server)
 * @param storageReadOnly      the storage folder is mounted read-only (e.g. a config folder the backend writes)
 * @param loopbackPublishedPorts container ports published on 127.0.0.1 only (random host port), never 0.0.0.0
 */
public record InfrastructureContainerRequest(
        String role,
        String imageName,
        String containerUser,
        List<String> environment,
        Path storageRootDirectory,
        Path storageDirectoryPath,
        String storageContainerPath,
        String networkName,
        List<String> networkAliases,
        double cpuLimit,
        long memoryBytes,
        long pidsLimit,
        Map<String, String> sysctls,
        boolean storageReadOnly,
        List<Integer> loopbackPublishedPorts
) {

    public InfrastructureContainerRequest {
        loopbackPublishedPorts = loopbackPublishedPorts == null ? List.of() : List.copyOf(loopbackPublishedPorts);
        environment = environment == null ? List.of() : List.copyOf(environment);
        networkAliases = networkAliases == null ? List.of() : List.copyOf(networkAliases);
        sysctls = sysctls == null ? Map.of() : Map.copyOf(sysctls);
    }

    /** Writable storage, nothing published (the package proxies). */
    public InfrastructureContainerRequest(String role, String imageName, String containerUser, List<String> environment,
                                          Path storageRootDirectory, Path storageDirectoryPath,
                                          String storageContainerPath, String networkName, List<String> networkAliases,
                                          double cpuLimit, long memoryBytes, long pidsLimit, Map<String, String> sysctls) {
        this(role, imageName, containerUser, environment, storageRootDirectory, storageDirectoryPath,
                storageContainerPath, networkName, networkAliases, cpuLimit, memoryBytes, pidsLimit, sysctls, false, List.of());
    }

    @Override
    public String toString() {
        return "InfrastructureContainerRequest[" + role + ", " + imageName + "]";
    }
}
