package com.securedev.backend.terminal;

import com.securedev.backend.runtime.WorkspaceShellOutputListener;
import com.securedev.backend.runtime.WorkspaceShellSession;

import java.time.Instant;
import java.util.List;

/**
 * Starts and tracks the one Docker container of each workspace.
 */
public interface WorkspaceContainerService {

    /**
     * Same access checks as the file routes (caller's own workspace, still a member, project ACTIVE,
     * workspace READY), then reuses, restarts or creates the container. One caller at a time per workspace.
     *
     * @throws org.springframework.web.server.ResponseStatusException 404 no access / not the caller's,
     *         409 project disabled or workspace not ready, 503 Docker could not start the container
     */
    RunningWorkspaceContainer ensureWorkspaceContainerRunning(Long actingUserAccountId, String workspaceId);

    /**
     * Feature I4: the workspace's container if it is RUNNING now, without any access check and without starting it
     * (callers check access first). INTERNAL: the container id never leaves the server.
     */
    java.util.Optional<RunningWorkspaceContainer> findRunningWorkspaceContainer(String workspaceId);

    /** Marks the workspace's container as in use now (keeps the idle reaper away). */
    void recordWorkspaceContainerActivity(String workspaceId);

    /**
     * Interactive bash in an already running container (call {@link #ensureWorkspaceContainerRunning} first).
     *
     * @throws org.springframework.web.server.ResponseStatusException 503 if Docker refuses
     */
    WorkspaceShellSession openWorkspaceShell(RunningWorkspaceContainer runningWorkspaceContainer, int columns, int rows,
                                             WorkspaceShellOutputListener workspaceShellOutputListener);

    /** RUNNING containers whose last activity is before the cutoff (the reaper also checks open terminals). */
    List<CompanyWorkspaceId> findRunningWorkspaceIdsIdleSince(Instant idleCutoff);

    /** Stops (keeps) the container; audited WORKSPACE_CONTAINER_STOPPED with the fixed reason. No-op if not running. */
    void stopWorkspaceContainer(String workspaceId, String safeReason);

    /** Removes the container (and any leftover with its label) and forgets it; audited. No-op if there is none. */
    void removeWorkspaceContainer(String workspaceId, String safeReason);

    /** {@link #removeWorkspaceContainer} for every container of the project. @return how many were removed */
    int removeProjectWorkspaceContainers(Long sharedProjectId, String safeReason);

    /**
     * Rows whose container no longer exists in Docker (e.g. "docker rm" by an admin) are reset, audited
     * WORKSPACE_CONTAINER_STOPPED "removed outside SecureDev". @return how many
     */
    int forgetContainersRemovedOutsideSecureDev();

    /**
     * Labelled (managed-by=securedev) workspace containers whose workspace row no longer exists are removed;
     * unlabelled containers are never seen, installer containers (no workspace label) are skipped.
     *
     * @return how many were removed
     */
    int removeOrphanedWorkspaceContainers();

    /**
     * Feature I2: removes workspace networks whose workspace no longer exists (labelled networks of role
     * "workspace" only).
     *
     * @return how many were removed
     */
    int removeOrphanedWorkspaceNetworks();

    /** Feature O3: the same, for a terminal: only roles that may change code (403 for read-only access). */
    RunningWorkspaceContainer ensureTerminalContainerRunning(Long actingUserAccountId, String workspaceId);
}
