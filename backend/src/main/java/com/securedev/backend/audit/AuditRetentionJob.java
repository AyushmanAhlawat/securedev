package com.securedev.backend.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** J4.6: audit rows are kept {@code securedev.audit.retention} (default 400 days = 13 months; daily at 03:50). */
@Component
public class AuditRetentionJob {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuditRetentionJob.class);

    private final AuditService auditService;

    public AuditRetentionJob(AuditService auditService) {
        this.auditService = auditService;
    }

    @Scheduled(cron = "0 50 3 * * *")
    public void deleteExpiredAuditEvents() {
        int deleted = auditService.deleteExpired();
        if (deleted > 0) {
            LOGGER.info("Deleted {} audit row(s) past their retention", deleted);
        }
    }
}
