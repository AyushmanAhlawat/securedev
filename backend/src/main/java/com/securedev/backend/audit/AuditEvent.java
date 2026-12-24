package com.securedev.backend.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * One row per security-relevant action. Insert-only (no setters).
 * Uses plain ids instead of JPA relations so the audit module stays independent.
 */
@Entity
@Table(
        name = "audit_events",
        indexes = {
                @Index(name = "idx_audit_company_project_time", columnList = "company_id, shared_project_id, occurred_at"),
                @Index(name = "idx_audit_company_actor_time", columnList = "company_id, actor_user_account_id, occurred_at"),
                @Index(name = "idx_audit_occurred_at", columnList = "occurred_at")
        }
)
public class AuditEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long auditEventId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 40)
    private AuditEventType auditEventType;

    /** Feature O1: whose event it is; null only for system events tied to no company (e.g. a rejected webhook). */
    @Column(name = "company_id", updatable = false)
    private Long companyId;

    /** Who did it (null only if not signed in, e.g. a denied anonymous request). */
    @Column(name = "actor_user_account_id")
    private Long actorUserAccountId;

    /** Which project (null for project-less events like sign-in). */
    @Column(name = "shared_project_id")
    private Long sharedProjectId;

    /** What it was done to, e.g. "src/App.java" or "invited: rahul-dev". Never file contents or tokens. */
    @Column(length = 500)
    private String auditTargetDescription;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    /** Required by JPA. */
    protected AuditEvent() {
    }

    public AuditEvent(Long companyId, AuditEventType auditEventType, Long actorUserAccountId,
                      Long sharedProjectId, String auditTargetDescription) {
        this.companyId = companyId;
        this.auditEventType = auditEventType;
        this.actorUserAccountId = actorUserAccountId;
        this.sharedProjectId = sharedProjectId;
        this.auditTargetDescription = auditTargetDescription;
    }

    @PrePersist
    void onCreate() {
        this.occurredAt = Instant.now();
    }

    public Long getAuditEventId() { return auditEventId; }
    public Long getCompanyId() { return companyId; }
    public AuditEventType getAuditEventType() { return auditEventType; }
    public Long getActorUserAccountId() { return actorUserAccountId; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public String getAuditTargetDescription() { return auditTargetDescription; }
    public Instant getOccurredAt() { return occurredAt; }
}