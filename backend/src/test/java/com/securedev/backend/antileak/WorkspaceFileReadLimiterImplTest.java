package com.securedev.backend.antileak;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class WorkspaceFileReadLimiterImplTest {

    private static final Long USER_ACCOUNT_ID = 7L;
    private static final Long OTHER_USER_ACCOUNT_ID = 8L;
    private static final Long SHARED_PROJECT_ID = 2L;

    private final AuditService auditService = mock(AuditService.class);
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-16T10:00:00Z"));

    /** Per project: its bulk-read threshold (0 = off); projects not listed use the server's default. */
    private final java.util.Map<Long, Integer> projectThresholds = new java.util.HashMap<>();

    private WorkspaceFileReadLimiter limiterWith(int readsPerMinute, int bulkReadDistinctFiles) {
        ProjectAntiLeakSettingsService settings = mock(ProjectAntiLeakSettingsService.class);
        org.mockito.Mockito.when(settings.bulkReadThresholdOf(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation ->
                projectThresholds.getOrDefault(invocation.<Long>getArgument(0), bulkReadDistinctFiles));
        return new WorkspaceFileReadLimiterImpl(
                new AntiLeakProperties(readsPerMinute, bulkReadDistinctFiles, Duration.ofMinutes(10), 0), auditService,
                settings, clock);
    }

    @Test
    void bulkReadDetectionFollowsEachProjectsOwnSetting() {
        Long quietProject = 3L;
        Long strictProject = 4L;
        projectThresholds.put(quietProject, 0);
        projectThresholds.put(strictProject, 2);
        WorkspaceFileReadLimiter workspaceFileReadLimiter = limiterWith(0, 100);
        for (int file = 0; file < 5; file++) {
            workspaceFileReadLimiter.recordFileRead(USER_ACCOUNT_ID, quietProject, "src/F" + file + ".java");
        }
        verify(auditService, never()).recordAuditEvent(eq(AuditEventType.BULK_READ_SUSPECTED), any(), eq(quietProject), anyString());
        workspaceFileReadLimiter.recordFileRead(USER_ACCOUNT_ID, strictProject, "src/A.java");
        workspaceFileReadLimiter.recordFileRead(USER_ACCOUNT_ID, strictProject, "src/B.java");
        verify(auditService).recordAuditEvent(AuditEventType.BULK_READ_SUSPECTED, USER_ACCOUNT_ID, strictProject,
                "2 distinct files read within 10 minutes");
        // Reads in one project never count towards another's threshold.
        verify(auditService, never()).recordAuditEvent(eq(AuditEventType.BULK_READ_SUSPECTED), any(), eq(SHARED_PROJECT_ID), anyString());
    }

    @Test
    void overTheLimitGives429AndIsAuditedOncePerMinute() {
        WorkspaceFileReadLimiter workspaceFileReadLimiter = limiterWith(3, 0);
        for (int readIndex = 0; readIndex < 3; readIndex++) {
            workspaceFileReadLimiter.recordFileRead(USER_ACCOUNT_ID, SHARED_PROJECT_ID, "src/A.java");
        }
        for (int refusedRead = 0; refusedRead < 5; refusedRead++) {
            ResponseStatusException tooManyReads = assertThrows(ResponseStatusException.class,
                    () -> workspaceFileReadLimiter.recordFileRead(USER_ACCOUNT_ID, SHARED_PROJECT_ID, "src/A.java"));
            assertEquals(HttpStatus.TOO_MANY_REQUESTS.value(), tooManyReads.getStatusCode().value());
        }
        verify(auditService, times(1)).recordAuditEvent(eq(AuditEventType.FILE_READ_LIMITED), eq(USER_ACCOUNT_ID),
                eq(SHARED_PROJECT_ID), eq("over 3 file reads per minute"));

        // Other users are not affected; after a minute the user can read again.
        workspaceFileReadLimiter.recordFileRead(OTHER_USER_ACCOUNT_ID, SHARED_PROJECT_ID, "src/A.java");
        clock.advance(Duration.ofSeconds(61));
        workspaceFileReadLimiter.recordFileRead(USER_ACCOUNT_ID, SHARED_PROJECT_ID, "src/A.java");
    }

    /** Feature I2: installed packages never use up the member's read budget. */
    @Test
    void nodeModulesPathsAreNeverCounted() {
        WorkspaceFileReadLimiter workspaceFileReadLimiter = limiterWith(3, 0);
        for (int readIndex = 0; readIndex < 50; readIndex++) {
            workspaceFileReadLimiter.recordFileRead(USER_ACCOUNT_ID, SHARED_PROJECT_ID,
                    "frontend/node_modules/pkg-" + readIndex + "/index.js");
        }
        for (int readIndex = 0; readIndex < 3; readIndex++) {
            workspaceFileReadLimiter.recordFileRead(USER_ACCOUNT_ID, SHARED_PROJECT_ID, "src/A.java");
        }
        assertThrows(ResponseStatusException.class,
                () -> workspaceFileReadLimiter.recordFileRead(USER_ACCOUNT_ID, SHARED_PROJECT_ID, "src/A.java"),
                "own files are still limited");
        verify(auditService, never()).recordAuditEvent(eq(AuditEventType.BULK_READ_SUSPECTED), any(), any(), any());
    }

    @Test
    void bulkReadIsAlertedOncePerWindowWithoutBlocking() {
        WorkspaceFileReadLimiter workspaceFileReadLimiter = limiterWith(0, 4);
        for (int fileIndex = 0; fileIndex < 10; fileIndex++) {
            workspaceFileReadLimiter.recordFileRead(USER_ACCOUNT_ID, SHARED_PROJECT_ID, "src/File" + fileIndex + ".java");
        }
        verify(auditService, times(1)).recordAuditEvent(eq(AuditEventType.BULK_READ_SUSPECTED), eq(USER_ACCOUNT_ID),
                eq(SHARED_PROJECT_ID), eq("4 distinct files read within 10 minutes"));

        // Re-reading the same file again and again is not "bulk".
        clock.advance(Duration.ofMinutes(11));
        for (int readIndex = 0; readIndex < 20; readIndex++) {
            workspaceFileReadLimiter.recordFileRead(USER_ACCOUNT_ID, SHARED_PROJECT_ID, "src/Same.java");
        }
        verify(auditService, times(1)).recordAuditEvent(eq(AuditEventType.BULK_READ_SUSPECTED), anyLong(), anyLong(),
                anyString());

        // A new window can raise a new alert.
        for (int fileIndex = 0; fileIndex < 4; fileIndex++) {
            workspaceFileReadLimiter.recordFileRead(USER_ACCOUNT_ID, SHARED_PROJECT_ID, "docs/Page" + fileIndex + ".md");
        }
        verify(auditService, times(2)).recordAuditEvent(eq(AuditEventType.BULK_READ_SUSPECTED), anyLong(), anyLong(),
                anyString());
    }

    @Test
    void zeroDisablesEachLimit() {
        WorkspaceFileReadLimiter workspaceFileReadLimiter = limiterWith(0, 0);
        for (int fileIndex = 0; fileIndex < 500; fileIndex++) {
            workspaceFileReadLimiter.recordFileRead(USER_ACCOUNT_ID, SHARED_PROJECT_ID, "src/File" + fileIndex + ".java");
        }
        verify(auditService, never()).recordAuditEvent(any(), any(), any(), any());
    }

    /** Fixed clock that tests can move forward. */
    private static final class MutableClock extends Clock {

        private Instant currentInstant;

        MutableClock(Instant startInstant) {
            this.currentInstant = startInstant;
        }

        void advance(Duration duration) {
            currentInstant = currentInstant.plus(duration);
        }

        @Override
        public Instant instant() {
            return currentInstant;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    }
}
