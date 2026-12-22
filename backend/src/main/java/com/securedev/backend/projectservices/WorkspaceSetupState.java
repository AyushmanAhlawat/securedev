package com.securedev.backend.projectservices;

/** One workspace's run of the confirmed setup commands. */
public enum WorkspaceSetupState {
    RUNNING,
    SUCCEEDED,
    FAILED,
    TIMED_OUT
}
