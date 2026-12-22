package com.securedev.backend.antileak;

import com.securedev.backend.antileak.dto.ReportWorkspaceSecurityEventRequest;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class WorkspaceSecurityEventServiceImpl implements WorkspaceSecurityEventService {

    static final String TOO_MANY_REPORTS_MESSAGE = "Too many security event reports. Please wait a minute.";
    private static final Duration REPORT_LIMIT_WINDOW = Duration.ofMinutes(1);
    private static final int MAX_TRACKED_USERS = 10_000;

    private final WorkspaceService workspaceService;
    private final AuditService auditService;
    private final AntiLeakProperties antiLeakProperties;
    private final Clock clock = Clock.systemUTC();
    /** Per user: report times in the last minute (at most securityEventsPerMinute entries). */
    private final Map<Long, Deque<Instant>> recentReportTimesByUser = new ConcurrentHashMap<>();

    public WorkspaceSecurityEventServiceImpl(WorkspaceService workspaceService, AuditService auditService,
                                             AntiLeakProperties antiLeakProperties) {
        this.workspaceService = workspaceService;
        this.auditService = auditService;
        this.antiLeakProperties = antiLeakProperties;
    }

    @Override
    public void reportSecurityEvent(Long actingUserAccountId, String workspaceId,
                                    ReportWorkspaceSecurityEventRequest request) {
        WorkspaceAccessContext workspaceAccessContext =
                workspaceService.requireWorkspaceAccess(actingUserAccountId, workspaceId);
        if (!tryRecordReport(actingUserAccountId)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, TOO_MANY_REPORTS_MESSAGE);
        }
        // Fixed enum name + number only: nothing the browser typed reaches the audit log.
        auditService.recordAuditEvent(AuditEventType.BROWSER_SECURITY_EVENT, actingUserAccountId,
                workspaceAccessContext.projectAccessGrant().sharedProjectId(),
                request.type().name() + " x" + request.count());
    }

    /** Sliding one-minute window per user; false = over the limit (0 disables the limit). */
    private boolean tryRecordReport(Long actingUserAccountId) {
        int securityEventsPerMinute = antiLeakProperties.securityEventsPerMinute();
        if (securityEventsPerMinute <= 0) {
            return true;
        }
        Instant now = clock.instant();
        Instant windowStart = now.minus(REPORT_LIMIT_WINDOW);
        if (recentReportTimesByUser.size() > MAX_TRACKED_USERS) {
            recentReportTimesByUser.values().removeIf(reportTimes -> {
                synchronized (reportTimes) {
                    return reportTimes.isEmpty() || !reportTimes.peekLast().isAfter(windowStart);
                }
            });
        }
        Deque<Instant> recentReportTimes =
                recentReportTimesByUser.computeIfAbsent(actingUserAccountId, id -> new ArrayDeque<>());
        synchronized (recentReportTimes) {
            while (!recentReportTimes.isEmpty() && !recentReportTimes.peekFirst().isAfter(windowStart)) {
                recentReportTimes.pollFirst();
            }
            if (recentReportTimes.size() >= securityEventsPerMinute) {
                return false;
            }
            recentReportTimes.addLast(now);
            return true;
        }
    }
}
