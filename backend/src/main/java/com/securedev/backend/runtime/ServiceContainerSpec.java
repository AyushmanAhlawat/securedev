package com.securedev.backend.runtime;

import java.util.List;
import java.util.Map;

/**
 * A checked, hardened service container. Built ONLY by {@link ServiceContainerSpecFactory}; the root filesystem
 * is always read-only and the network mode is always "container:&lt;the workspace container&gt;".
 */
public record ServiceContainerSpec(
        String containerName,
        String imageReference,
        String containerUser,
        List<String> command,
        List<String> environment,
        Map<String, String> labels,
        List<WorkspaceContainerMount> mounts,
        Map<String, String> tmpfsMounts,
        String networkMode,
        List<String> droppedCapabilities,
        List<String> securityOptions,
        long nanoCpus,
        long memoryBytes,
        long memorySwapBytes,
        long pidsLimit
) {

    public ServiceContainerSpec {
        command = List.copyOf(command);
        environment = List.copyOf(environment);
        labels = Map.copyOf(labels);
        mounts = List.copyOf(mounts);
        tmpfsMounts = Map.copyOf(tmpfsMounts);
        droppedCapabilities = List.copyOf(droppedCapabilities);
        securityOptions = List.copyOf(securityOptions);
    }

    /** No env values, no host paths. */
    @Override
    public String toString() {
        return "ServiceContainerSpec[" + containerName + ", " + imageReference + "]";
    }
}
