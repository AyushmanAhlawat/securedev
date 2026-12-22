package com.securedev.backend.audit;

import org.springframework.data.domain.Pageable;
import com.securedev.backend.company.TenantRepository;

import java.util.List;

/** Database access for AuditEvent. Used only by AuditServiceImpl. */
public interface AuditEventRepository extends TenantRepository<AuditEvent, Long> {

    /** Newest first; Pageable limits how many rows come back. */
    List<AuditEvent> findByCompanyIdAndSharedProjectIdOrderByOccurredAtDesc(Long companyId, Long sharedProjectId,
                                                                         Pageable pageable);
}