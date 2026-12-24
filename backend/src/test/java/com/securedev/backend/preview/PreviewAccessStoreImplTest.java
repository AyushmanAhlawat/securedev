package com.securedev.backend.preview;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Feature I4: tickets are single use and short-lived; cookies last 8 h, end with their preview, 403 when turned off. */
class PreviewAccessStoreImplTest {

    private static final PreviewGrant GRANT = new PreviewGrant("abcdefghijklmnopqrst", 1L, 7L, "ws-aaaa1111", 2L, 5173);
    private static final PreviewGrant OTHER_PROJECT_GRANT = new PreviewGrant("bbcdefghijklmnopqrst", 1L, 8L, "ws-bbbb2222", 3L, 5173);

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-21T10:00:00Z"));
    private final PreviewAccessStoreImpl previewAccessStore = new PreviewAccessStoreImpl(TestPreviewProperties.defaults(),
            new com.securedev.backend.sharedstate.InMemorySharedStateStore(new Clock() {
                @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(java.time.ZoneId zone) { return this; }
                @Override public Instant instant() { return now.get(); }
            }));

    @Test
    void aTicketWorksOnceAndOnlyWithin30Seconds() {
        String ticket = previewAccessStore.issueTicket(GRANT);
        assertTrue(ticket.matches("[A-Za-z0-9_-]{43}"));
        assertEquals(GRANT, previewAccessStore.redeemTicket(ticket).orElseThrow());
        assertTrue(previewAccessStore.redeemTicket(ticket).isEmpty(), "single use");

        String lateTicket = previewAccessStore.issueTicket(GRANT);
        now.set(now.get().plusSeconds(30));
        assertTrue(previewAccessStore.redeemTicket(lateTicket).isEmpty(), "expired at 30 s");
        assertTrue(previewAccessStore.redeemTicket("not-a-ticket").isEmpty());
        assertTrue(previewAccessStore.redeemTicket(null).isEmpty());
    }

    @Test
    void aCookieLasts8HoursAndEndsWithItsPreview() {
        String cookie = previewAccessStore.issueCookie(GRANT);
        String otherCookie = previewAccessStore.issueCookie(GRANT);
        assertNotEquals(cookie, otherCookie);
        now.set(now.get().plus(Duration.ofHours(8)).minusSeconds(1));
        assertEquals(GRANT, previewAccessStore.findCookie(cookie).orElseThrow().previewGrant());
        now.set(now.get().plusSeconds(1));
        assertTrue(previewAccessStore.findCookie(cookie).isEmpty(), "expired at 8 h");

        now.set(Instant.parse("2026-12-21T10:00:00Z"));
        previewAccessStore.revokePreview(GRANT.previewId());
        assertTrue(previewAccessStore.findCookie(otherCookie).isEmpty(), "closed preview: unknown");
    }

    @Test
    void turningPreviewOffKeepsCookiesAs403UntilItIsTurnedOnAgain() {
        String cookie = previewAccessStore.issueCookie(GRANT);
        String otherProjectCookie = previewAccessStore.issueCookie(OTHER_PROJECT_GRANT);
        String ticket = previewAccessStore.issueTicket(GRANT);

        previewAccessStore.markProjectTurnedOff(2L);
        previewAccessStore.revokePreview(GRANT.previewId()); // the close that follows

        assertTrue(previewAccessStore.findCookie(cookie).orElseThrow().turnedOff());
        assertFalse(previewAccessStore.findCookie(otherProjectCookie).orElseThrow().turnedOff(), "other projects untouched");
        assertTrue(previewAccessStore.redeemTicket(ticket).isEmpty(), "open tickets end at once");

        previewAccessStore.forgetTurnedOffProject(2L);
        assertTrue(previewAccessStore.findCookie(cookie).isEmpty(), "on again: the old cookie is simply unknown");
        assertTrue(previewAccessStore.findCookie(otherProjectCookie).isPresent());
    }
}
