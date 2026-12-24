package com.securedev.backend.audit;

import org.springframework.data.domain.Pageable;
import com.securedev.backend.company.TenantRepository;

import java.util.List;

/** Database access for AuditEvent. Used only by AuditServiceImpl. */
public interface AuditEventRepository extends TenantRepository<AuditEvent, Long> {

    /** Feature M: Home "my recent actions" as a keyset page (newest first, id below the cursor). */
    @org.springframework.data.jpa.repository.Query("""
            SELECT a FROM AuditEvent a WHERE a.companyId = :companyId AND a.actorUserAccountId = :actor
              AND a.auditEventType IN :types AND (:cursor IS NULL OR a.auditEventId < :cursor)
            ORDER BY a.auditEventId DESC
            """)
    List<AuditEvent> findMyActivityPage(@org.springframework.data.repository.query.Param("companyId") Long companyId,
                                        @org.springframework.data.repository.query.Param("actor") Long actor,
                                        @org.springframework.data.repository.query.Param("types") java.util.Collection<AuditEventType> types,
                                        @org.springframework.data.repository.query.Param("cursor") Long cursor, Pageable pageable);

    /** Feature M: the team's actions in these projects as a keyset page. */
    @org.springframework.data.jpa.repository.Query("""
            SELECT a FROM AuditEvent a WHERE a.companyId = :companyId AND a.sharedProjectId IN :projects
              AND a.auditEventType IN :types AND (:cursor IS NULL OR a.auditEventId < :cursor)
            ORDER BY a.auditEventId DESC
            """)
    List<AuditEvent> findTeamActivityPage(@org.springframework.data.repository.query.Param("companyId") Long companyId,
                                          @org.springframework.data.repository.query.Param("projects") java.util.Collection<Long> projects,
                                          @org.springframework.data.repository.query.Param("types") java.util.Collection<AuditEventType> types,
                                          @org.springframework.data.repository.query.Param("cursor") Long cursor, Pageable pageable);

    /** Newest first; Pageable limits how many rows come back. */
    List<AuditEvent> findByCompanyIdAndSharedProjectIdOrderByOccurredAtDesc(Long companyId, Long sharedProjectId,
                                                                         Pageable pageable);

    /** J4.6 retention: rows older than the configured retention, every company (and system rows). */
    @com.securedev.backend.company.AllCompanies("Daily retention job: audit rows older than securedev.audit.retention")
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("DELETE FROM AuditEvent a WHERE a.occurredAt < :cutoff")
    int deleteOccurredBefore(@org.springframework.data.repository.query.Param("cutoff") java.time.Instant cutoff);
}