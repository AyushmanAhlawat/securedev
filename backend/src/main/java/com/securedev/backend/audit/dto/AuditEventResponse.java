package com.securedev.backend.audit.dto;

import com.securedev.backend.audit.AuditEvent;

import java.time.Instant;

/** One audit row as shown to the project owner. */
public record AuditEventResponse(
        Long auditEventId,
        String auditEventType,
        Long actorUserAccountId,
        Long sharedProjectId,
        String auditTargetDescription,
        Instant occurredAt
) {
    public static AuditEventResponse from(AuditEvent auditEvent) {
        return new AuditEventResponse(
                auditEvent.getAuditEventId(),
                auditEvent.getAuditEventType().name(),
                auditEvent.getActorUserAccountId(),
                auditEvent.getSharedProjectId(),
                auditEvent.getAuditTargetDescription(),
                auditEvent.getOccurredAt());
    }
}