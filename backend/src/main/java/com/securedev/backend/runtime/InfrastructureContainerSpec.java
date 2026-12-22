package com.securedev.backend.runtime;

import java.util.List;
import java.util.Map;

/**
 * A checked, hardened long-running service container. Built ONLY by
 * {@link WorkspaceContainerSpecFactory#createInfrastructureContainerSpec}; the root filesystem is always read-only.
 *
 * @param tmpfsMounts            container path → tmpfs options
 * @param loopbackPublishedPorts container ports published on 127.0.0.1 only, on a random host port
 */
public record InfrastructureContainerSpec(
        String containerName,
        String imageName,
        String role,
        String containerUser,
        List<String> environment,
        Map<String, String> labels,
        List<WorkspaceContainerMount> mounts,
        Map<String, String> tmpfsMounts,
        String networkName,
        List<String> networkAliases,
        List<String> droppedCapabilities,
        List<String> securityOptions,
        Map<String, String> sysctls,
        long nanoCpus,
        long memoryBytes,
        long memorySwapBytes,
        long pidsLimit,
        List<Integer> loopbackPublishedPorts
) {

    public InfrastructureContainerSpec {
        loopbackPublishedPorts = List.copyOf(loopbackPublishedPorts);
        environment = List.copyOf(environment);
        labels = Map.copyOf(labels);
        mounts = List.copyOf(mounts);
        tmpfsMounts = Map.copyOf(tmpfsMounts);
        networkAliases = List.copyOf(networkAliases);
        droppedCapabilities = List.copyOf(droppedCapabilities);
        securityOptions = List.copyOf(securityOptions);
        sysctls = Map.copyOf(sysctls);
    }

    @Override
    public String toString() {
        return "InfrastructureContainerSpec[" + containerName + ", " + imageName + "]";
    }
}
