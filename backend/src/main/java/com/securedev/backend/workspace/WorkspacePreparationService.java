package com.securedev.backend.workspace;

/**
 * Background worker that turns a CREATING workspace into READY (or FAILED):
 * GitHub App token → project mirror refresh → fast local clone.
 */
public interface WorkspacePreparationService {

    /**
     * Runs on the bounded "workspacePreparationExecutor" pool and returns immediately to the caller.
     * Never throws for git/GitHub errors: the workspace becomes FAILED instead.
     *
     * @throws org.springframework.core.task.TaskRejectedException if the queue is full (caller marks FAILED)
     */
    void prepareWorkspace(WorkspacePreparationRequestedEvent workspacePreparationRequestedEvent);

    /** Marks one workspace FAILED in its own transaction (e.g. when the queue was full). */
    void markWorkspacePreparationFailed(String workspaceId);

    /**
     * At startup: workspaces left CREATING by a stopped server will never finish, so mark them FAILED
     * (a new POST then retries them).
     *
     * @return how many workspaces were changed
     */
    int failInterruptedWorkspacePreparations();
}
