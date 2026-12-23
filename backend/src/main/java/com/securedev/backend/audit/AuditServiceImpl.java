package com.securedev.backend.audit;

import com.securedev.backend.company.CompanyContext;
import org.springframework.context.ApplicationEventPublisher;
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
    private final ApplicationEventPublisher applicationEventPublisher;

    public AuditServiceImpl(AuditEventRepository auditEventRepository, CompanyContext companyContext,
                            ApplicationEventPublisher applicationEventPublisher) {
        this.auditEventRepository = auditEventRepository;
        this.companyContext = companyContext;
        this.applicationEventPublisher = applicationEventPublisher;
    }

    /**
     * REQUIRES_NEW = saved in its OWN transaction, so the audit row is kept
     * even when the caller's action fails and rolls back (needed for ACCESS_DENIED).
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordAuditEvent(AuditEventType auditEventType, Long actorUserAccountId,
                                 Long sharedProjectId, String auditTargetDescription) {
        recordAuditEvent(auditEventType, actorUserAccountId, sharedProjectId, auditTargetDescription, null);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordAuditEvent(AuditEventType auditEventType, Long actorUserAccountId, Long sharedProjectId,
                                 String auditTargetDescription, Long subjectUserAccountId) {
        Long companyId = companyContext.requireCompanyId();
        String target = truncate(auditTargetDescription);
        auditEventRepository.save(new AuditEvent(companyId, auditEventType, actorUserAccountId, sharedProjectId, target));
        applicationEventPublisher.publishEvent(new AuditRecordedEvent(companyId, auditEventType, actorUserAccountId,
                sharedProjectId, target, subjectUserAccountId));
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