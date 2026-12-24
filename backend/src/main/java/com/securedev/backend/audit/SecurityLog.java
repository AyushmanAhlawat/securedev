package com.securedev.backend.audit;

/**
 * J4.1: security-relevant audit events also go to the security log file (logger {@value #LOGGER_NAME}) as one JSON
 * line: the event type and ids only, never the audit's target text (paths, reasons) or anything from a request.
 */
public interface SecurityLog {

    String LOGGER_NAME = "securedev.security";

    void record(AuditEventType auditEventType, Long companyId, Long actorUserAccountId, Long sharedProjectId,
                Long subjectUserAccountId);
}
