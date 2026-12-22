package com.securedev.backend.audit;

/** What happened. Stored as text in the DB, so never rename existing values. */
public enum AuditEventType {
    USER_SIGNED_IN,
    PROJECT_CONNECTED,
    PROJECT_MEMBER_INVITED,
    PROJECT_MEMBER_REMOVED,
    WORKSPACE_OPENED,
    FILE_OPENED,
    FILE_SAVED,
    /** Feature C2: a new file was created through the API. Target: its workspace-relative path (never content). */
    WORKSPACE_FILE_CREATED,
    /** Feature C2: a new folder was created (also each missing parent). Target: its workspace-relative path. */
    WORKSPACE_FOLDER_CREATED,
    ACCESS_DENIED,
    /** A repo was cloned into a new workspace with a GitHub App token. */
    REPOSITORY_CLONED,
    /** A member created their own securedev/&lt;login&gt;/... branch. Target: branch name. */
    BRANCH_CREATED,
    /** Target: "branch @ sha". Never file contents. */
    COMMIT_CREATED,
    /** Target: "branch @ sha". Never tokens. */
    BRANCH_PUSHED,
    /** Target: "head -> base PR #n". */
    PULL_REQUEST_OPENED,
    /** A webhook call failed the signature check. Actor null. Target: reason + delivery id only. */
    GITHUB_WEBHOOK_REJECTED,
    /** A GitHub push made SecureDev fetch the project's mirror. Actor null. Target: repo + delivery id. */
    REPOSITORY_MIRROR_REFRESHED,
    /** GitHub App access was suspended/removed. Actor null. Target: repo + new status. */
    PROJECT_DISABLED,
    /** Access came back (unsuspend or owner reconnect). Target: repo + reason. */
    PROJECT_ENABLED,
    /** A workspace (row, work tree and git store) was deleted. Target: workspace id. */
    WORKSPACE_DELETED,
    /** A user went over the file reads per minute limit (recorded once per minute). Target: the limit. */
    FILE_READ_LIMITED,
    /** A user read many distinct files in a short window (once per window). Target: threshold + window. */
    BULK_READ_SUSPECTED,
    /** The owner changed a project's anti-leak settings. Target: "old -> new" values. */
    ANTI_LEAK_SETTINGS_CHANGED,
    /** The browser reported a blocked action or suspicious event. Target: "&lt;type&gt; x&lt;count&gt;". */
    BROWSER_SECURITY_EVENT,
    /** The owner confirmed the project's tool versions. Target: "old -> new" tool@version list. */
    PROJECT_TOOLCHAINS_CHANGED,
    /** A tool@version was installed into the shared toolchain store. Target: "tool@version arch (size)". */
    TOOLCHAIN_INSTALLED,
    /** A toolchain install failed (never READY). Target: "tool@version arch: fixed reason". */
    TOOLCHAIN_INSTALL_FAILED,
    /** A browser terminal was opened. Target: workspace id. Typed commands are never recorded. */
    TERMINAL_SESSION_OPENED,
    /** Target: "workspace id: duration, bytes in, bytes out, close reason". Never terminal content. */
    TERMINAL_SESSION_CLOSED,
    /** A workspace container was created or started. Target: "workspace id (image)". */
    WORKSPACE_CONTAINER_STARTED,
    /** A workspace container was stopped or removed. Target: "workspace id: fixed reason". */
    WORKSPACE_CONTAINER_STOPPED,
    /** The owner changed the read-only build files shared with folder members. Target: "old -> new" names. */
    BUILD_FILES_CHANGED,
    /** GitHub reports a different default branch (connect or push webhook). Target: "repo: old -> new". */
    PROJECT_DEFAULT_BRANCH_CHANGED,
    /** A workspace took in the default branch. Target: "workspace id: MERGED|FAST_FORWARDED sha7". */
    WORKSPACE_UPDATED_FROM_DEFAULT_BRANCH,
    /** An update stopped on conflicts and was rolled back. Target: "workspace id: N files" (count only). */
    WORKSPACE_UPDATE_CONFLICT,
    /** A member discarded uncommitted changes. Target: "workspace id: N files" (count only). */
    WORKSPACE_CHANGES_DISCARDED,
    /** The owner posted an announcement. Target: "announcement #id" (never its text). */
    ANNOUNCEMENT_POSTED,
    /** The owner deleted an announcement. Target: "announcement #id". */
    ANNOUNCEMENT_DELETED,
    /** A package proxy container (gateway or npm cache) was started and is healthy. Actor null. Target: role (image). */
    PACKAGE_PROXY_STARTED,
    /** A package proxy was found unhealthy, stopped or missing and is being restarted. Actor null. Target: role: state. */
    PACKAGE_PROXY_UNHEALTHY,
    /** The owner confirmed the project's services/env/setup. Target: "vN: counts" (never names' values). */
    PROJECT_SERVICES_CHANGED,
    /** A workspace's setup commands all succeeded. Actor null. Target: "ws: vN, M commands, Ds" (status/duration only). */
    WORKSPACE_SETUP_COMPLETED,
    /** A workspace's setup failed or timed out. Actor null. Target: "ws: vN, command i of M failed (exit X), Ds". */
    WORKSPACE_SETUP_FAILED,
    /** Feature C2: the workspace's user asked to run the setup again. Target: "ws: vN, attempt K". */
    WORKSPACE_SETUP_RERUN_REQUESTED,
    /** The owner turned app preview on or off for the project. Target: "preview turned on|off". */
    PREVIEW_SETTING_CHANGED,
    /** A member opened a preview of their workspace. Target: "ws: port N". */
    PREVIEW_OPENED,
    /** A preview was closed. Target: "ws: port N, R requests, B bytes (fixed reason)" (counts only). */
    PREVIEW_CLOSED,
    /** One preview served more than the configured volume in the window. Target: "ws: port N, X MB in M min". */
    PREVIEW_HIGH_VOLUME
}