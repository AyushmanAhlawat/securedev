package com.securedev.backend.audit;

import com.securedev.backend.audit.dto.AuditEventResponse;

import java.util.List;

/**
 * The ONE way other modules write to the audit log.
 * Never pass file contents, tokens or secrets as the target description.
 */
public interface AuditService {

    /** Newest first. The caller must already have checked that the user is the project OWNER. */
    List<AuditEventResponse> listProjectAuditEvents(Long sharedProjectId, int maxAuditEventCount);

    /**
     * @param actorUserAccountId     who did it (null if unknown)
     * @param sharedProjectId        which project (null for sign-in)
     * @param auditTargetDescription what it was done to, e.g. "src/App.java" (max 500 chars, longer is cut)
     */
    /** Recorded in the current company ({@code CompanyContext}). */
    void recordAuditEvent(AuditEventType auditEventType, Long actorUserAccountId,
                          Long sharedProjectId, String auditTargetDescription);

    /**
     * The same, naming the member it is about (e.g. whose role changed) for their alert; that id is not stored in the
     * audit row.
     */
    void recordAuditEvent(AuditEventType auditEventType, Long actorUserAccountId, Long sharedProjectId,
                          String auditTargetDescription, Long subjectUserAccountId);

    /** Feature O1: an event tied to no company (e.g. a webhook that matches no installation). */
    void recordSystemAuditEvent(AuditEventType auditEventType, String auditTargetDescription);

    /** J4.6: deletes audit rows older than the retention; returns how many. */
    int deleteExpired();
}
