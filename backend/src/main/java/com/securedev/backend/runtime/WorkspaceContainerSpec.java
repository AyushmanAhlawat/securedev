package com.securedev.backend.runtime;

import java.util.List;
import java.util.Map;

/**
 * Everything Docker needs to create one workspace container. Built ONLY by
 * {@link WorkspaceContainerSpecFactory}, which applies the hardening and checks every host path.
 *
 * @param containerUser        "uid:gid"
 * @param tmpfsMounts          container path → tmpfs options
 * @param nanoCpus             1_000_000_000 = one CPU
 * @param memorySwapBytes      equal to memoryBytes, so the container gets no swap
 */
public record WorkspaceContainerSpec(
        String containerName,
        String imageName,
        String workspaceId,
        String containerUser,
        String workingDirectory,
        List<String> command,
        List<String> environment,
        Map<String, String> labels,
        List<WorkspaceContainerMount> mounts,
        Map<String, String> tmpfsMounts,
        String networkMode,
        boolean readOnlyRootFilesystem,
        List<String> droppedCapabilities,
        List<String> securityOptions,
        long nanoCpus,
        long memoryBytes,
        long memorySwapBytes,
        long pidsLimit
) {

    public WorkspaceContainerSpec {
        command = List.copyOf(command);
        environment = List.copyOf(environment);
        labels = Map.copyOf(labels);
        mounts = List.copyOf(mounts);
        tmpfsMounts = Map.copyOf(tmpfsMounts);
        droppedCapabilities = List.copyOf(droppedCapabilities);
        securityOptions = List.copyOf(securityOptions);
    }

    /** No env values (they may be project dev values), no host paths. */
    @Override
    public String toString() {
        return "WorkspaceContainerSpec[" + containerName + ", " + imageName + ", network " + networkMode + "]";
    }
}
