package com.securedev.backend.audit;

/**
 * Home dashboard: an audit row was saved (published after its own commit). Alerts are made from these.
 *
 * @param subjectUserAccountId the member the event is about when that is not the actor (role or access changed,
 *                             their setup failed); never stored in the audit row
 */
public record AuditRecordedEvent(Long companyId, AuditEventType auditEventType, Long actorUserAccountId,
                                 Long sharedProjectId, String auditTargetDescription, Long subjectUserAccountId) {
}
