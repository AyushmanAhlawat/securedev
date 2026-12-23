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

    /** Retention: alerts are kept 90 days. */
    @AllCompanies("Daily retention job: alerts older than 90 days, every company")
    @Modifying
    @Query("DELETE FROM Alert a WHERE a.createdAt < :cutoff")
    int deleteCreatedBefore(@Param("cutoff") Instant cutoff);
}
