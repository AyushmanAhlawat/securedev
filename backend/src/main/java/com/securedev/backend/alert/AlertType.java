package com.securedev.backend.alert;

/**
 * Home dashboard: what an alert is about, its severity, and who receives it (see AuditAlertRouter and the hooks).
 * About yourself: ACCESS_CHANGED .. GITHUB_IDENTITY_UNLINKED. members.manage / members.invite: INVITE_ACCEPTED, MEMBER_REMOVED.
 * audit.view: SECURITY_*. github.manage / projects.manage: GITHUB_ACCESS_REMOVED .. PROJECT_ENABLED.
 */
public enum AlertType {
    ACCESS_CHANGED(AlertSeverity.INFO),
    DEFAULT_BRANCH_UPDATED(AlertSeverity.INFO),
    SETUP_FAILED(AlertSeverity.IMPORTANT),
    TEST_FAILED(AlertSeverity.IMPORTANT),
    TEST_GATE_BYPASSED(AlertSeverity.IMPORTANT),
    SERVICE_FAILED(AlertSeverity.IMPORTANT),
    PREVIEW_DISABLED(AlertSeverity.INFO),
    PREVIEW_ENABLED(AlertSeverity.INFO),
    ANTI_LEAK_SETTINGS_CHANGED(AlertSeverity.INFO),
    SESSION_NEW(AlertSeverity.INFO),
    PASSWORD_CHANGED(AlertSeverity.IMPORTANT),
    GITHUB_IDENTITY_UNLINKED(AlertSeverity.IMPORTANT),
    INVITE_ACCEPTED(AlertSeverity.INFO),
    MEMBER_REMOVED(AlertSeverity.INFO),
    SECURITY_ACCOUNT_LOCKED(AlertSeverity.CRITICAL),
    SECURITY_BACKUP_CODE_USED(AlertSeverity.IMPORTANT),
    SECURITY_BULK_READ(AlertSeverity.CRITICAL),
    GITHUB_ACCESS_REMOVED(AlertSeverity.CRITICAL),
    INSTALLATION_SUSPENDED(AlertSeverity.CRITICAL),
    PROJECT_DISABLED(AlertSeverity.IMPORTANT),
    PROJECT_ENABLED(AlertSeverity.INFO),
    /** J5.1: a workspace or one of its services reached its warning level or its disk limit. */
    DISK_LIMIT(AlertSeverity.IMPORTANT),
    /** Feature M: a message from a member (its level is the message's; this default is not used). */
    MESSAGE(AlertSeverity.INFO);

    private final AlertSeverity severity;

    AlertType(AlertSeverity severity) {
        this.severity = severity;
    }

    public AlertSeverity severity() {
        return severity;
    }
}
