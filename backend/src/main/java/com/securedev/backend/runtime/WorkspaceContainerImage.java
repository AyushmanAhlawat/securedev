package com.securedev.backend.runtime;

/** Which L0 image a workspace container runs. */
public enum WorkspaceContainerImage {
    BASE,
    /** Base + Tauri v2 Linux libraries. */
    TAURI
}
