package com.securedev.backend.project;

/** Whether SecureDev may still use the project's GitHub repo. Stored as text: never rename values. */
public enum SharedProjectStatus {
    ACTIVE,
    /** The App installation is suspended on GitHub; unsuspending makes the project ACTIVE again. */
    APP_SUSPENDED,
    /** The App was uninstalled or the repo was removed from it; the owner must reconnect the repo. */
    APP_ACCESS_REMOVED
}
