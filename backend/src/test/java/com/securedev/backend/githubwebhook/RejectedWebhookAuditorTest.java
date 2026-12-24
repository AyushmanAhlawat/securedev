package com.securedev.backend.githubwebhook;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/** J4.4: spam fills at most 5 rows a minute plus one count row; real misconfigurations still show their ids. */
class RejectedWebhookAuditorTest {

    @Test
    void theFirstFivePerMinuteGetRowsTheRestOneCountRow() {
        AuditService auditService = mock(AuditService.class);
        List<String> rows = new ArrayList<>();
        doAnswer(call -> rows.add(call.getArgument(1))).when(auditService)
                .recordSystemAuditEvent(eq(AuditEventType.GITHUB_WEBHOOK_REJECTED), org.mockito.ArgumentMatchers.anyString());
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-24T10:00:00Z"));
        Clock clock = new Clock() {
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId zone) { return this; }
            public Instant instant() { return now.get(); }
        };
        RejectedWebhookAuditorImpl auditor = new RejectedWebhookAuditorImpl(auditService, clock);

        for (int index = 0; index < 1000; index++) {
            auditor.rejected("missing signature", index < 2 ? "d" + index : null);
        }
        assertEquals(5, rows.size());
        assertEquals("missing signature (delivery d0)", rows.getFirst());

        auditor.flushEndedWindow();
        assertEquals(5, rows.size(), "the window is still open");
        now.set(now.get().plus(Duration.ofSeconds(61)));
        auditor.flushEndedWindow();
        assertEquals(6, rows.size());
        assertEquals("995 more deliveries rejected within a minute (not recorded one by one)", rows.get(5));

        auditor.rejected("invalid signature", null);
        assertEquals(7, rows.size(), "a new window records again");
        now.set(now.get().plus(Duration.ofMinutes(5)));
        auditor.flushEndedWindow();
        assertEquals(7, rows.size(), "nothing suppressed: no count row");
    }
}
