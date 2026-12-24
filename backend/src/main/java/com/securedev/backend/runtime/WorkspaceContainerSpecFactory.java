package com.securedev.backend.runtime;

import java.nio.file.Path;
import java.util.List;

/**
 * The ONE place that decides how a workspace container is locked down: no network, user 1000:1000,
 * all capabilities dropped, no-new-privileges, read-only root, small tmpfs, limits, and only three mounts
 * (workspace rw, toolchain store ro, private cache rw) whose host paths must resolve inside their roots.
 */
public interface WorkspaceContainerSpecFactory {

    /**
     * @throws WorkspaceContainerSpecRefusedException if any host path is outside its root, is (or contains)
     *         a forbidden folder or the Docker socket, or the request is malformed. The message has no paths.
     */
    WorkspaceContainerSpec createWorkspaceContainerSpec(WorkspaceContainerRequest workspaceContainerRequest);

    /**
     * The mise installer: same lockdown as a workspace container EXCEPT network on; the only mount is the
     * staging folder at /store, which must be inside the toolchain store root. Never a workspace or repo.
     *
     * @throws WorkspaceContainerSpecRefusedException bad mise arguments or a store folder outside its root
     */
    WorkspaceContainerSpec createInstallerContainerSpec(InstallerContainerRequest installerContainerRequest);

    /**
     * A long-running service (package gateway, npm cache): non-root, read-only root, all capabilities dropped,
     * no-new-privileges, limits, labels managed-by + kind + role. The ONLY writable mount is the storage folder,
     * which must be strictly inside its root and never touch workspaces, caches, toolchains, git data or Docker.
     *
     * @throws WorkspaceContainerSpecRefusedException on a bad name, user, alias, variable, sysctl or folder
     */
    InfrastructureContainerSpec createInfrastructureContainerSpec(InfrastructureContainerRequest infrastructureContainerRequest);

    /**
     * J1: a production start-up probe — the workspace lockdown (no network, all capabilities dropped, read-only root,
     * limits) running {@code command} as {@code containerUser} with ONE folder mounted rw at /workspace (as in a real
     * workspace container, so the file helper's self-test works there), which must be
     * strictly inside {@code rootDirectory} and never a forbidden folder.
     */
    WorkspaceContainerSpec createProbeContainerSpec(String imageName, String containerUser, Path rootDirectory,
                                                    Path probeDirectory, List<String> command);
}
