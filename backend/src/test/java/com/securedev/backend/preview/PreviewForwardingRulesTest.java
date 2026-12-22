package com.securedev.backend.preview;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Feature I4: cookies in both directions, the body limit, the per-preview rate limit and the volume window. */
class PreviewForwardingRulesTest {

    private static final String PREVIEW_HOST = "abcdefghijklmnopqrst.preview.localhost";

    @Test
    void onlyTheAppsOwnCookiesReachTheApp() {
        assertEquals("theme=dark; cart=3", PreviewForwarderImpl.withoutSecureDevCookies(
                "securedev_preview=abc; theme=dark; JSESSIONID=XYZ; cart=3; XSRF-TOKEN=t"));
        assertNull(PreviewForwarderImpl.withoutSecureDevCookies("securedev_preview=abc; JSESSIONID=XYZ"));
        assertNull(PreviewForwarderImpl.withoutSecureDevCookies(null));
    }

    @Test
    void theAppMaySetHostOnlyCookiesButNoneWiderThanThePreviewHost() {
        assertTrue(PreviewForwarderImpl.isSafeSetCookie("session=1; Path=/; HttpOnly", PREVIEW_HOST));
        assertTrue(PreviewForwarderImpl.isSafeSetCookie("session=1; Domain=" + PREVIEW_HOST + "; Path=/", PREVIEW_HOST));
        assertTrue(PreviewForwarderImpl.isSafeSetCookie("session=1; Domain=." + PREVIEW_HOST.toUpperCase(), PREVIEW_HOST));
        assertFalse(PreviewForwarderImpl.isSafeSetCookie("wide=1; Domain=preview.localhost", PREVIEW_HOST));
        assertFalse(PreviewForwarderImpl.isSafeSetCookie("wide=1; path=/; domain=localhost", PREVIEW_HOST));
        assertFalse(PreviewForwarderImpl.isSafeSetCookie("other=1; Domain=zzzzzzzzzzzzzzzzzzzz.preview.localhost", PREVIEW_HOST));
        assertFalse(PreviewForwarderImpl.isSafeSetCookie("securedev_preview=evil; Path=/", PREVIEW_HOST), "never ours");
        assertFalse(PreviewForwarderImpl.isSafeSetCookie("JSESSIONID=evil; Path=/", PREVIEW_HOST));
    }

    @Test
    void aBodyOverTheLimitFailsEvenWithoutAContentLength() throws IOException {
        PreviewForwarderImpl.BodyLimitInputStream withinLimit =
                new PreviewForwarderImpl.BodyLimitInputStream(new ByteArrayInputStream(new byte[100]), 100);
        assertEquals(100, withinLimit.readAllBytes().length);
        PreviewForwarderImpl.BodyLimitInputStream overLimit =
                new PreviewForwarderImpl.BodyLimitInputStream(new ByteArrayInputStream(new byte[101]), 100);
        assertThrows(IOException.class, overLimit::readAllBytes);
        assertTrue(overLimit.limitExceeded());
    }

    @Test
    void theRateLimitAllowsABurstThenRefillsPerSecond() {
        OpenPreview openPreview = new OpenPreview(new PreviewGrant("abcdefghijklmnopqrst", 1L, 1L, "ws-r", 1L, 5173), Instant.now());
        long start = 1_000_000_000L;
        for (int request = 0; request < 5; request++) {
            assertTrue(openPreview.tryAcquireRequest(2, 5, start));
        }
        assertFalse(openPreview.tryAcquireRequest(2, 5, start), "burst used up");
        assertTrue(openPreview.tryAcquireRequest(2, 5, start + 500_000_000L), "half a second refills one");
        assertFalse(openPreview.tryAcquireRequest(2, 5, start + 500_000_000L));
    }

    @Test
    void highVolumeIsReportedOncePerWindow() {
        OpenPreview openPreview = new OpenPreview(new PreviewGrant("abcdefghijklmnopqrst", 1L, 1L, "ws-v", 1L, 5173), Instant.now());
        Instant start = Instant.parse("2026-12-21T10:00:00Z");
        Duration window = Duration.ofMinutes(10);
        assertFalse(openPreview.recordBytesServed(600, start, 1000, window));
        assertTrue(openPreview.recordBytesServed(600, start.plusSeconds(60), 1000, window), "1200 > 1000");
        assertFalse(openPreview.recordBytesServed(5000, start.plusSeconds(120), 1000, window), "once per window");
        assertTrue(openPreview.recordBytesServed(1001, start.plus(window), 1000, window), "a new window");
        assertEquals(7201, openPreview.bytesServed());
    }

    @Test
    void closeCodesThatCannotBeSentAreReplaced() {
        assertEquals(1000, PreviewWebSocketBridgeImpl.sendableStatus(1005, null).getCode());
        assertEquals(1000, PreviewWebSocketBridgeImpl.sendableStatus(1006, null).getCode());
        assertEquals(1011, PreviewWebSocketBridgeImpl.sendableStatus(1015, null).getCode());
        assertEquals(1011, PreviewWebSocketBridgeImpl.sendableStatus(2000, null).getCode());
        assertEquals(4001, PreviewWebSocketBridgeImpl.sendableStatus(4001, "custom").getCode());
    }
}
