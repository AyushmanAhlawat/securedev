package com.securedev.backend.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Set;

@Component
public class SecurityLogImpl implements SecurityLog {

    private static final Logger SECURITY_LOGGER = LoggerFactory.getLogger(LOGGER_NAME);

    /** Sign-ins, lockouts, credentials, access refusals, anti-leak, bypasses, role and trust changes. */
    static final Set<AuditEventType> SECURITY_EVENT_TYPES = EnumSet.of(
            AuditEventType.USER_SIGNED_IN, AuditEventType.LOGIN_SUCCEEDED, AuditEventType.LOGIN_FAILED,
            AuditEventType.ACCOUNT_LOCKED, AuditEventType.LOGIN_EMAIL_CODE_SENT, AuditEventType.ENROLMENT_EMAIL_CODE_USED,
            AuditEventType.BACKUP_EMAIL_CODE_USED, AuditEventType.RECOVERY_CODE_USED, AuditEventType.RECOVERY_CODES_REGENERATED,
            AuditEventType.TOTP_ENROLLED, AuditEventType.PASSWORD_RESET_REQUESTED, AuditEventType.PASSWORD_RESET,
            AuditEventType.PASSWORD_CHANGED, AuditEventType.PASSWORD_CHANGE_REFUSED, AuditEventType.SESSIONS_REVOKED,
            AuditEventType.ACCESS_DENIED, AuditEventType.FILE_READ_LIMITED, AuditEventType.BULK_READ_SUSPECTED,
            AuditEventType.BROWSER_SECURITY_EVENT, AuditEventType.ANTI_LEAK_SETTINGS_CHANGED,
            AuditEventType.PREVIEW_SETTING_CHANGED, AuditEventType.PREVIEW_HIGH_VOLUME,
            AuditEventType.GITHUB_WEBHOOK_REJECTED, AuditEventType.GITHUB_WEBHOOK_UNKNOWN_INSTALLATION,
            AuditEventType.GITHUB_INSTALLATION_REFUSED, AuditEventType.GITHUB_IDENTITY_LINK_REFUSED,
            AuditEventType.TEST_GATE_BYPASSED, AuditEventType.TEST_GATE_MODE_CHANGED,
            AuditEventType.MEMBER_ROLE_CHANGED, AuditEventType.MEMBER_REMOVED, AuditEventType.ROLE_CREATED,
            AuditEventType.ROLE_UPDATED, AuditEventType.ROLE_DELETED, AuditEventType.INVITE_CREATED,
            AuditEventType.INVITE_ACCEPTED, AuditEventType.COMPANY_SETTINGS_CHANGED, AuditEventType.PROJECT_DISABLED);

    @Override
    public void record(AuditEventType auditEventType, Long companyId, Long actorUserAccountId, Long sharedProjectId,
                       Long subjectUserAccountId) {
        if (!SECURITY_EVENT_TYPES.contains(auditEventType)) {
            return;
        }
        LoggingEventBuilder line = (auditEventType == AuditEventType.ACCESS_DENIED || auditEventType == AuditEventType.LOGIN_FAILED
                || auditEventType == AuditEventType.ACCOUNT_LOCKED || auditEventType == AuditEventType.GITHUB_WEBHOOK_REJECTED
                || auditEventType == AuditEventType.BULK_READ_SUSPECTED || auditEventType == AuditEventType.TEST_GATE_BYPASSED
                ? SECURITY_LOGGER.atWarn() : SECURITY_LOGGER.atInfo())
                .addKeyValue("event", auditEventType.name());
        addId(line, "companyId", companyId);
        addId(line, "actorUserId", actorUserAccountId);
        addId(line, "projectId", sharedProjectId);
        addId(line, "subjectUserId", subjectUserAccountId);
        line.log("security event");
    }

    private static void addId(LoggingEventBuilder line, String key, Long id) {
        if (id != null) {
            line.addKeyValue(key, id);
        }
    }
}
