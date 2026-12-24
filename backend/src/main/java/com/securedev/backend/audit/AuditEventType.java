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
    /** C2 Part 3: a file or folder moved. Target: "<from> -> <to>" (paths through AuditedPaths, never content). */
    WORKSPACE_FILE_RENAMED,
    /** C2 Part 3: a file or folder deleted. Target: "<path>, file|folder|recursive, N entries". */
    WORKSPACE_FILE_DELETED,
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
    PREVIEW_HIGH_VOLUME,

    // ---------- Feature O2: accounts and sign-in (counts, methods, ids only: never passwords, codes or tokens) ----
    /** A sign-up was started (system event: no company yet). Target: "signup #id". */
    SIGNUP_STARTED,
    /** A sign-up's email was verified (system event). Target: "signup #id". */
    SIGNUP_EMAIL_VERIFIED,
    /** A company was created by its signer (the first OWNER). Target: the company's short name. */
    COMPANY_CREATED,
    /** An authenticator app was confirmed for the actor. */
    TOTP_ENROLLED,
    /** Password and second step done. Target: "method: totp | email code | recovery code". */
    LOGIN_SUCCEEDED,
    /** A sign-in failed. Target: the step that failed ("password", "code"), never what was typed. */
    LOGIN_FAILED,
    /** Too many failed sign-ins: the account is locked for a while. */
    ACCOUNT_LOCKED,
    /** A backup email code was sent for sign-in (the user is told by email when one is used). */
    LOGIN_EMAIL_CODE_SENT,
    /**
     * O2-G2: a password-checked account without an authenticator proved its email address with a code; only now may
     * it set one up.
     */
    ENROLMENT_EMAIL_CODE_USED,
    /** A backup email code was used to sign in. */
    BACKUP_EMAIL_CODE_USED,
    /** A recovery code was used to sign in. Target: "N left". */
    RECOVERY_CODE_USED,
    /** A password-reset link was emailed. */
    PASSWORD_RESET_REQUESTED,
    /** The password was changed with a reset link (all sessions are ended). */
    PASSWORD_RESET,
    /** Sessions were ended (sign out elsewhere, reset). Target: "N session(s)". */
    SESSIONS_REVOKED,

    // ---------- Feature O4: GitHub per company, onboarding ----------
    /** The owner started "Connect GitHub" (opened GitHub's authorize page). */
    GITHUB_CONNECT_STARTED,
    /** GitHub's authorize page came back for the pending connect. Target: "GitHub user <login>". */
    GITHUB_CONNECT_AUTHORIZED,
    /** A GitHub App installation was linked to the company. Target: "installation #id (account)". */
    GITHUB_INSTALLATION_LINKED,
    /** Connect GitHub was refused. Target: "<callback|choose>: <fixed reason>" (GitHub's error category at most). */
    GITHUB_INSTALLATION_REFUSED,
    /** A webhook named an installation no company has linked (system event). Target: "installation #id, event". */
    GITHUB_WEBHOOK_UNKNOWN_INSTALLATION,
    /** The owner chose "do this later" for inviting the team. */
    ONBOARDING_INVITE_SKIPPED,

    // ---------- Feature O3: roles, permissions, invites ----------
    /** A project member's folder changed. Target: "<member> -> <folder|whole project>". */
    PROJECT_MEMBER_FOLDER_CHANGED,
    /** An invite was sent. Target: "invite #id: <role>, N project(s)". */
    INVITE_CREATED,
    /** An invite was sent again (new link, old one stops). Target: "invite #id". */
    INVITE_RESENT,
    /** An invite was revoked. Target: "invite #id". */
    INVITE_REVOKED,
    /** An invite was accepted. Target: "invite #id: user #id". */
    INVITE_ACCEPTED,
    /** A member's role changed. Target: "user #id: <old> -> <new>". */
    MEMBER_ROLE_CHANGED,
    /** A member was removed from the company. Target: "user #id: N project access(es), N session(s)". */
    MEMBER_REMOVED,
    /** A custom role was created. Target: "<name>: N permission(s)". */
    ROLE_CREATED,
    /** A custom role's name or permissions changed. Target: "<name>: N permission(s)". */
    ROLE_UPDATED,
    /** A custom role was deleted. Target: "<name>". */
    ROLE_DELETED,
    /** Settings: a member changed their own display name. No target. */
    PROFILE_UPDATED,
    /** Settings: a member changed their password (current password checked). Target: "N other session(s) ended". */
    PASSWORD_CHANGED,
    /** Settings: a password change was refused because the current password was wrong. No target. */
    PASSWORD_CHANGE_REFUSED,
    /** Settings: new recovery codes replaced the old ones (a current authenticator code checked). No target. */
    RECOVERY_CODES_REGENERATED,
    /** Settings: a member linked their GitHub identity (no token kept). Target: "GitHub user <login>". */
    GITHUB_IDENTITY_LINKED,
    /** Settings: linking a GitHub identity was refused. Target: the reason (denied, taken, github error). */
    GITHUB_IDENTITY_LINK_REFUSED,
    /** Settings: a member unlinked their GitHub identity (a current authenticator code checked). Target: "GitHub user <login>". */
    GITHUB_IDENTITY_UNLINKED,
    /** Settings: the company's details changed. Target: the names of the changed fields. */
    COMPANY_SETTINGS_CHANGED,
    /** Settings: GitHub access checked again. Target: "N repositories, N disabled, N enabled". */
    GITHUB_ACCESS_CHECKED,
    /** Feature T: a project's test definition was confirmed. Target: "vN confirmed: N commands, timeout Ns". */
    TEST_DEFINITION_CONFIRMED,
    /** Feature T: the test gate mode changed. Target: "OFF -> REQUIRED". */
    TEST_GATE_MODE_CHANGED,
    /** Feature T: tests started in a workspace. Target: "<workspace>: <sha7>, N commands" (never the command text). */
    TEST_RUN_STARTED,
    /** Feature T: the tests passed. Target: "<workspace>: <sha7>, N commands, Ns". */
    TEST_RUN_PASSED,
    /** Feature T: the tests failed or timed out. Target: "<workspace>: <sha7>, <status/command N of M>, Ns". */
    TEST_RUN_FAILED,
    /** Feature T: a push / pull request went out without passing tests (project.tests.bypass). Target: branch, sha7,
     *  why the gate blocked, and the person's reason (capped, one line). */
    TEST_GATE_BYPASSED,
    /** Feature T: in WARN mode, a push / pull request went out without passing tests. Target: branch, sha7, why. */
    TEST_GATE_WARNING,
    /** Feature M: a message was sent. Target: metadata only, "level=INFO audience=PROJECT recipients=N" (never text). */
    MESSAGE_SENT,
    /** Feature M: a member muted or unmuted a project channel or a sender. Target: "mute PROJECT 12" / "unmute SENDER 7". */
    MESSAGE_MUTE_CHANGED
}
