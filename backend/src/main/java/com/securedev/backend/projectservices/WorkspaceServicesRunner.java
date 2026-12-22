package com.securedev.backend.projectservices;

import java.nio.file.Path;
import java.util.Map;

/**
 * Runs a workspace's project services (the owner-CONFIRMED ones only) next to its workspace container, in that
 * container's network namespace: reachable on localhost, gateway only, no internet. Data lives in a private
 * per-workspace folder &lt;service-data root&gt;/&lt;workspaceId&gt;/&lt;alias&gt;.
 */
public interface WorkspaceServicesRunner {

    /**
     * Pulls (server-side, by digest) and starts every confirmed service; recreates one whose definition, image or
     * workspace container changed; removes services that are no longer confirmed. Call right after the workspace
     * container is running. Each service is tried on its own: one that fails is recorded (see servicesStatus) and
     * the others still start.
     *
     * @return how many services are running for the workspace
     * @throws com.securedev.backend.runtime.WorkspaceContainerRuntimeException Docker could not even be asked
     */
    int ensureWorkspaceServicesRunning(String workspaceId, Long sharedProjectId, String workspaceContainerId,
                                       Path workspaceDirectory);

    /** Stops them (data kept). No-op without services. */
    void stopWorkspaceServices(String workspaceId);

    /** Removes the containers (data kept). */
    void removeWorkspaceServices(String workspaceId);

    /**
     * Deletes &lt;root&gt;/&lt;workspaceId&gt; (all service data of a deleted workspace). Links are removed, never
     * followed; an invalid id or a folder outside the root is refused (logged, never thrown).
     *
     * @return true if something was deleted
     */
    boolean deleteWorkspaceServiceData(String workspaceId);

    /**
     * The confirmed workspace env values of the project (dev values; never log them). Empty if none.
     */
    Map<String, String> confirmedWorkspaceEnvironment(Long sharedProjectId);

    /**
     * One line per confirmed service: running, stopped, failed (with a fixed reason) or not started. The caller has
     * checked access. Never logs, env values or paths.
     */
    com.securedev.backend.projectservices.dto.WorkspaceServicesStatusResponse servicesStatus(String workspaceId,
                                                                                            Long sharedProjectId);
}
