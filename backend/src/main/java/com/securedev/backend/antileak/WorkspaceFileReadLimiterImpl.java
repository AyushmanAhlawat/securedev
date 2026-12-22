package com.securedev.backend.antileak;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory, per-user sliding windows. Memory is bounded: per user at most readsPerMinute timestamps and
 * bulkReadDistinctFiles paths; idle users are dropped once more than MAX_TRACKED_USERS are tracked.
 * Counts reset on restart (good enough for slowing down scripted copying).
 */
@Service
public class WorkspaceFileReadLimiterImpl implements WorkspaceFileReadLimiter {

    static final String READ_LIMITED_MESSAGE = "Too many file reads. Please wait a minute and try again.";
    private static final Duration READ_LIMIT_WINDOW = Duration.ofMinutes(1);
    private static final int MAX_TRACKED_USERS = 10_000;

    private static final String INSTALLED_PACKAGES_FOLDER = "node_modules";

    private final AntiLeakProperties antiLeakProperties;
    private final AuditService auditService;
    private final Clock clock;
    private final Map<Long, UserFileReadHistory> fileReadHistoryByUser = new ConcurrentHashMap<>();

    @Autowired
    public WorkspaceFileReadLimiterImpl(AntiLeakProperties antiLeakProperties, AuditService auditService) {
        this(antiLeakProperties, auditService, Clock.systemUTC());
    }

    /** For tests: a controllable clock. */
    WorkspaceFileReadLimiterImpl(AntiLeakProperties antiLeakProperties, AuditService auditService, Clock clock) {
        this.antiLeakProperties = antiLeakProperties;
        this.auditService = auditService;
        this.clock = clock;
    }

    private static boolean isInstalledPackagePath(String normalizedRelativePath) {
        if (normalizedRelativePath == null) {
            return false;
        }
        for (String pathSegment : normalizedRelativePath.split("/")) {
            if (INSTALLED_PACKAGES_FOLDER.equalsIgnoreCase(pathSegment)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void recordFileRead(Long userAccountId, Long sharedProjectId, String normalizedRelativePath) {
        if (antiLeakProperties.readsPerMinute() <= 0 && antiLeakProperties.bulkReadDistinctFiles() <= 0) {
            return;
        }
        // Feature I2: installed packages are hidden (404) before any read; should one ever get here, it must
        // not use up the member's budget for their own code.
        if (isInstalledPackagePath(normalizedRelativePath)) {
            return;
        }
        Instant now = clock.instant();
        evictIdleHistoriesIfTooMany(now);
        UserFileReadHistory fileReadHistory =
                fileReadHistoryByUser.computeIfAbsent(userAccountId, id -> new UserFileReadHistory());
        FileReadDecision fileReadDecision;
        synchronized (fileReadHistory) {
            fileReadDecision = fileReadHistory.recordFileRead(now, sharedProjectId + ":" + normalizedRelativePath);
        }
        // Audit outside the lock; descriptions hold limits only, never paths or contents.
        if (fileReadDecision.auditReadLimited()) {
            auditService.recordAuditEvent(AuditEventType.FILE_READ_LIMITED, userAccountId, sharedProjectId,
                    "over " + antiLeakProperties.readsPerMinute() + " file reads per minute");
        }
        if (fileReadDecision.auditBulkRead()) {
            auditService.recordAuditEvent(AuditEventType.BULK_READ_SUSPECTED, userAccountId, sharedProjectId,
                    antiLeakProperties.bulkReadDistinctFiles() + " distinct files read within "
                            + antiLeakProperties.bulkReadWindow().toMinutes() + " minutes");
        }
        if (fileReadDecision.rejected()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, READ_LIMITED_MESSAGE);
        }
    }

    private void evictIdleHistoriesIfTooMany(Instant now) {
        if (fileReadHistoryByUser.size() <= MAX_TRACKED_USERS) {
            return;
        }
        Duration longestWindow = antiLeakProperties.bulkReadWindow().compareTo(READ_LIMIT_WINDOW) > 0
                ? antiLeakProperties.bulkReadWindow()
                : READ_LIMIT_WINDOW;
        Instant idleBefore = now.minus(longestWindow);
        fileReadHistoryByUser.values().removeIf(fileReadHistory -> {
            synchronized (fileReadHistory) {
                return fileReadHistory.lastReadTime.isBefore(idleBefore);
            }
        });
    }

    /** What one read caused (decided under the user's lock, acted on outside it). */
    private record FileReadDecision(boolean rejected, boolean auditReadLimited, boolean auditBulkRead) {
    }

    /** One user's recent reads. Guarded by synchronizing on the instance. */
    private final class UserFileReadHistory {

        private final Deque<Instant> recentReadTimes = new ArrayDeque<>();
        /** "projectId:path" → last read time, oldest first. */
        private final LinkedHashMap<String, Instant> distinctFileLastReadTimes = new LinkedHashMap<>();
        private Instant lastReadTime = Instant.EPOCH;
        private Instant lastReadLimitedAuditTime;
        private Instant lastBulkReadAlertTime;

        FileReadDecision recordFileRead(Instant now, String distinctFileKey) {
            lastReadTime = now;
            if (isOverReadLimit(now)) {
                boolean auditReadLimited = lastReadLimitedAuditTime == null
                        || !lastReadLimitedAuditTime.isAfter(now.minus(READ_LIMIT_WINDOW));
                if (auditReadLimited) {
                    lastReadLimitedAuditTime = now;
                }
                return new FileReadDecision(true, auditReadLimited, false); // a refused read is not counted
            }
            return new FileReadDecision(false, false, recordDistinctFileRead(now, distinctFileKey));
        }

        private boolean isOverReadLimit(Instant now) {
            int readsPerMinute = antiLeakProperties.readsPerMinute();
            if (readsPerMinute <= 0) {
                return false;
            }
            Instant windowStart = now.minus(READ_LIMIT_WINDOW);
            while (!recentReadTimes.isEmpty() && !recentReadTimes.peekFirst().isAfter(windowStart)) {
                recentReadTimes.pollFirst();
            }
            if (recentReadTimes.size() >= readsPerMinute) {
                return true;
            }
            recentReadTimes.addLast(now);
            return false;
        }

        /** @return true if this read reaches the bulk threshold and no alert was raised in the current window */
        private boolean recordDistinctFileRead(Instant now, String distinctFileKey) {
            int bulkReadDistinctFiles = antiLeakProperties.bulkReadDistinctFiles();
            if (bulkReadDistinctFiles <= 0) {
                return false;
            }
            Instant windowStart = now.minus(antiLeakProperties.bulkReadWindow());
            Iterator<Map.Entry<String, Instant>> oldestFirst = distinctFileLastReadTimes.entrySet().iterator();
            while (oldestFirst.hasNext() && !oldestFirst.next().getValue().isAfter(windowStart)) {
                oldestFirst.remove();
            }
            distinctFileLastReadTimes.remove(distinctFileKey); // re-insert: keeps the map ordered by last read
            distinctFileLastReadTimes.put(distinctFileKey, now);
            if (distinctFileLastReadTimes.size() < bulkReadDistinctFiles) {
                return false;
            }
            boolean alertAlreadyRaised = lastBulkReadAlertTime != null && lastBulkReadAlertTime.isAfter(windowStart);
            if (alertAlreadyRaised) {
                distinctFileLastReadTimes.remove(distinctFileLastReadTimes.keySet().iterator().next()); // stay bounded
                return false;
            }
            lastBulkReadAlertTime = now;
            distinctFileLastReadTimes.clear();
            return true;
        }
    }
}
