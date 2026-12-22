package com.securedev.backend.audit;

import com.securedev.backend.company.CompanyContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.securedev.backend.audit.dto.AuditEventResponse;
import org.springframework.data.domain.PageRequest;

import java.util.List;

@Service
public class AuditServiceImpl implements AuditService {

    private static final int MAX_AUDIT_TARGET_DESCRIPTION_LENGTH = 500;

    private final AuditEventRepository auditEventRepository;
    private final CompanyContext companyContext;

    public AuditServiceImpl(AuditEventRepository auditEventRepository, CompanyContext companyContext) {
        this.auditEventRepository = auditEventRepository;
        this.companyContext = companyContext;
    }

    /**
     * REQUIRES_NEW = saved in its OWN transaction, so the audit row is kept
     * even when the caller's action fails and rolls back (needed for ACCESS_DENIED).
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordAuditEvent(AuditEventType auditEventType, Long actorUserAccountId,
                                 Long sharedProjectId, String auditTargetDescription) {
        auditEventRepository.save(new AuditEvent(
                companyContext.requireCompanyId(),
                auditEventType,
                actorUserAccountId,
                sharedProjectId,
                truncate(auditTargetDescription)));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSystemAuditEvent(AuditEventType auditEventType, String auditTargetDescription) {
        auditEventRepository.save(new AuditEvent(null, auditEventType, null, null, truncate(auditTargetDescription)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditEventResponse> listProjectAuditEvents(Long sharedProjectId, int maxAuditEventCount) {
        return auditEventRepository
                .findByCompanyIdAndSharedProjectIdOrderByOccurredAtDesc(companyContext.requireCompanyId(),
                        sharedProjectId, PageRequest.of(0, maxAuditEventCount))
                .stream()
                .map(AuditEventResponse::from)
                .toList();
    }

    private static String truncate(String auditTargetDescription) {
        if (auditTargetDescription == null
                || auditTargetDescription.length() <= MAX_AUDIT_TARGET_DESCRIPTION_LENGTH) {
            return auditTargetDescription;
        }
        return auditTargetDescription.substring(0, MAX_AUDIT_TARGET_DESCRIPTION_LENGTH);
    }
}