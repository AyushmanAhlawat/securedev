package com.securedev.backend.runtime;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * One project service (e.g. mongo) for one workspace: it joins the workspace container's network namespace, so
 * it is on the workspace's localhost and has the workspace's network (gateway only, no internet).
 *
 * @param imageReference        "name@sha256:…": the approved, server-pulled image
 * @param workspaceContainerId  the running workspace container whose network it shares
 * @param containerUser         "uid:gid", never root
 * @param environment           dev env values from the confirmed definition (never logged)
 * @param dataRootDirectory     the service-data root: dataDirectory must be strictly inside it
 * @param dataDirectory         &lt;root&gt;/&lt;workspaceId&gt;/&lt;alias&gt;, mounted rw at dataContainerPath
 * @param tmpfsPaths            other writable paths (tmpfs owned by containerUser)
 * @param initFile              optional file of the workspace (seed script), mounted READ-ONLY into initDirectory
 * @param workspaceDirectory    the workspace work tree: initFile must be strictly inside it
 * @param fingerprint           what this service was created from; a different one means "recreate"
 */
public record ServiceContainerRequest(
        Long companyId,
        String workspaceId,
        String alias,
        String imageReference,
        String workspaceContainerId,
        String containerUser,
        Map<String, String> environment,
        List<String> command,
        Path dataRootDirectory,
        Path dataDirectory,
        String dataContainerPath,
        List<String> tmpfsPaths,
        Path initFile,
        String initDirectory,
        Path workspaceDirectory,
        double cpuLimit,
        long memoryBytes,
        long pidsLimit,
        String fingerprint
) {

    public ServiceContainerRequest {
        environment = environment == null ? Map.of() : Map.copyOf(environment);
        command = command == null ? List.of() : List.copyOf(command);
        tmpfsPaths = tmpfsPaths == null ? List.of() : List.copyOf(tmpfsPaths);
    }

    @Override
    public String toString() {
        return "ServiceContainerRequest[" + workspaceId + "/" + alias + ", " + imageReference + "]";
    }
}
