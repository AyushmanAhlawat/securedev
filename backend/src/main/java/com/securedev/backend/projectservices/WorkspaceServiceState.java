package com.securedev.backend.projectservices;

/** What a member sees for one confirmed service of their workspace. */
public enum WorkspaceServiceState {
    /** Its container is running. */
    RUNNING,
    /** Stopped with the workspace (e.g. idle timeout); starts again with the next terminal. */
    STOPPED,
    /** Could not be pulled or started, or crashed: see the reason. */
    FAILED,
    /** Not started yet (the workspace has not been opened since the services were confirmed). */
    NOT_STARTED
}
