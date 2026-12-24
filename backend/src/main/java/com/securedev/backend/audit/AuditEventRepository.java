package com.securedev.backend.audit;

import org.springframework.data.domain.Pageable;
import com.securedev.backend.company.TenantRepository;

import java.util.List;

/** Database access for AuditEvent. Used only by AuditServiceImpl. */
public interface AuditEventRepository extends TenantRepository<AuditEvent, Long> {

    /** Home dashboard: my own recent actions of these kinds. */
    List<AuditEvent> findByCompanyIdAndActorUserAccountIdAndAuditEventTypeInOrderByOccurredAtDesc(
            Long companyId, Long actorUserAccountId, java.util.Collection<AuditEventType> auditEventTypes, Pageable pageable);

    /** Home dashboard: the team's recent actions of these kinds in these projects. */
    List<AuditEvent> findByCompanyIdAndSharedProjectIdInAndAuditEventTypeInOrderByOccurredAtDesc(
            Long companyId, java.util.Collection<Long> sharedProjectIds, java.util.Collection<AuditEventType> auditEventTypes,
            Pageable pageable);

    /** Newest first; Pageable limits how many rows come back. */
    List<AuditEvent> findByCompanyIdAndSharedProjectIdOrderByOccurredAtDesc(Long companyId, Long sharedProjectId,
                                                                         Pageable pageable);

    /** J4.6 retention: rows older than the configured retention, every company (and system rows). */
    @com.securedev.backend.company.AllCompanies("Daily retention job: audit rows older than securedev.audit.retention")
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("DELETE FROM AuditEvent a WHERE a.occurredAt < :cutoff")
    int deleteOccurredBefore(@org.springframework.data.repository.query.Param("cutoff") java.time.Instant cutoff);
}