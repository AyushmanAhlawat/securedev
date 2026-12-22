package com.securedev.backend.toolchain;

/** Stored as text (VARCHAR): never rename values. */
public enum ProjectToolchainState {
    /** Read from the repo's mise.toml / .tool-versions. Never used until the owner confirms. */
    PROPOSED,
    /** Picked by the owner from the approved list; resolved to an exact version. Used by containers. */
    CONFIRMED
}
