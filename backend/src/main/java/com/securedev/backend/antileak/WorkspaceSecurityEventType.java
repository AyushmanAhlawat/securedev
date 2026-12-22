package com.securedev.backend.antileak;

/** The only events a browser may report. Stored in audit text, so never rename existing values. */
public enum WorkspaceSecurityEventType {
    /** A copy larger than the project's copy line limit was blocked. */
    COPY_BLOCKED,
    /** Printing the editor was blocked. */
    PRINT_BLOCKED,
    /** The editor tab lost focus (e.g. switched to another app). */
    FOCUS_LOST,
    /** Browser developer tools seem to be open. */
    DEVTOOLS_OPENED
}
