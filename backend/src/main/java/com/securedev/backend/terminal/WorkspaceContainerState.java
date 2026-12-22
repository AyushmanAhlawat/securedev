package com.securedev.backend.terminal;

/** Last known state of a workspace's container. Stored as text (VARCHAR): never rename values. */
public enum WorkspaceContainerState {
    RUNNING,
    STOPPED,
    /** Docker could not create/start it; the next "ensure running" tries again with a new container. */
    FAILED
}
