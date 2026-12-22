package com.securedev.backend.toolchain;

/** Stored as text (VARCHAR): never rename values. */
public enum ToolchainInstallState {
    QUEUED,
    INSTALLING,
    /** Fully installed and moved into the store. Only ever set after a successful run. */
    READY,
    FAILED
}
