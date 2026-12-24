package com.securedev.backend.githubwebhook;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

@Component
public class RejectedWebhookAuditorImpl implements RejectedWebhookAuditor {

    static final int ROWS_PER_WINDOW = 5;
    static final Duration WINDOW = Duration.ofMinutes(1);

    private final AuditService auditService;
    private final Clock clock;
    private Instant windowStart = Instant.EPOCH;
    private int recordedInWindow;
    private int suppressedInWindow;

    @Autowired
    public RejectedWebhookAuditorImpl(AuditService auditService) {
        this(auditService, Clock.systemUTC());
    }

    RejectedWebhookAuditorImpl(AuditService auditService, Clock clock) {
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    public void rejected(String safeReason, String validDeliveryId) {
        int suppressedBefore;
        synchronized (this) {
            suppressedBefore = rollWindowIfOver();
            if (recordedInWindow >= ROWS_PER_WINDOW) {
                suppressedInWindow++;
                writeSummary(suppressedBefore);
                return;
            }
            recordedInWindow++;
        }
        writeSummary(suppressedBefore);
        auditService.recordSystemAuditEvent(AuditEventType.GITHUB_WEBHOOK_REJECTED,
                validDeliveryId == null ? safeReason : safeReason + " (delivery " + validDeliveryId + ")");
    }

    /** Once a minute: the count of the window that ended (if any were not recorded one by one). */
    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void flushEndedWindow() {
        int suppressed;
        synchronized (this) {
            suppressed = rollWindowIfOver();
        }
        writeSummary(suppressed);
    }

    /** Starts a new window when the current one is over; returns the ended window's unrecorded count. */
    private int rollWindowIfOver() {
        Instant now = clock.instant();
        if (now.isBefore(windowStart.plus(WINDOW))) {
            return 0;
        }
        int suppressed = suppressedInWindow;
        windowStart = now;
        recordedInWindow = 0;
        suppressedInWindow = 0;
        return suppressed;
    }

    private void writeSummary(int suppressed) {
        if (suppressed > 0) {
            auditService.recordSystemAuditEvent(AuditEventType.GITHUB_WEBHOOK_REJECTED,
                    suppressed + " more deliveries rejected within a minute (not recorded one by one)");
        }
    }
}
