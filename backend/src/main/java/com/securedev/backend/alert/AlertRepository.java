package com.securedev.backend.alert;

import com.securedev.backend.company.AllCompanies;
import com.securedev.backend.company.TenantRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AlertRepository extends TenantRepository<Alert, Long> {

    /** Newest first; beforeId pages back; severities null = all. */
    @Query("""
            SELECT a FROM Alert a
            WHERE a.companyId = :companyId AND a.recipientUserAccountId = :recipient
              AND (:beforeId IS NULL OR a.alertId < :beforeId)
              AND (:unreadOnly = false OR a.readAt IS NULL)
              AND a.severity IN :severities
            ORDER BY a.alertId DESC
            """)
    List<Alert> findPage(@Param("companyId") Long companyId, @Param("recipient") Long recipient,
                         @Param("beforeId") Long beforeId, @Param("unreadOnly") boolean unreadOnly,
                         @Param("severities") Collection<AlertSeverity> severities, Pageable pageable);

    long countByCompanyIdAndRecipientUserAccountIdAndReadAtIsNull(Long companyId, Long recipientUserAccountId);

    Optional<Alert> findByCompanyIdAndRecipientUserAccountIdAndAlertId(Long companyId, Long recipientUserAccountId,
                                                                       Long alertId);

    @Modifying
    @Query("""
            UPDATE Alert a SET a.readAt = :now
            WHERE a.companyId = :companyId AND a.recipientUserAccountId = :recipient AND a.readAt IS NULL
            """)
    int markAllRead(@Param("companyId") Long companyId, @Param("recipient") Long recipient, @Param("now") Instant now);

    /** Feature M: unread inbox rows per level (one indexed GROUP BY: idx_user_alert_unread). */
    @Query("""
            SELECT a.severity, COUNT(a) FROM Alert a
            WHERE a.companyId = :companyId AND a.recipientUserAccountId = :recipient AND a.readAt IS NULL
            GROUP BY a.severity
            """)
    List<Object[]> countUnreadByLevel(@Param("companyId") Long companyId, @Param("recipient") Long recipient);

    @Modifying
    @Query("""
            UPDATE Alert a SET a.readAt = :now
            WHERE a.companyId = :companyId AND a.recipientUserAccountId = :recipient AND a.readAt IS NULL
              AND a.severity IN :levels
            """)
    int markAllReadIn(@Param("companyId") Long companyId, @Param("recipient") Long recipient,
                      @Param("levels") Collection<AlertSeverity> levels, @Param("now") Instant now);

    Optional<Alert> findFirstByCompanyIdAndRecipientUserAccountIdAndMessageId(Long companyId, Long recipientUserAccountId,
                                                                              Long messageId);

    /** Retention: system alerts are kept securedev.alerts.retention (90 days); message rows go with their message. */
    @AllCompanies("Daily retention job: system alerts older than the retention, every company")
    @Modifying
    @Query("DELETE FROM Alert a WHERE a.createdAt < :cutoff AND a.messageId IS NULL")
    int deleteCreatedBefore(@Param("cutoff") Instant cutoff);
}
