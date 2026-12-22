package com.securedev.backend.preview;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Feature I4 decision 1 on real sockets: a second Tomcat listener on its own port serves only preview hosts; the
 * API listener never serves a preview host; the preview cookie on the wire is host-only/HttpOnly/Lax; no session
 * cookie and no ticket in the logs (security DEBUG logging on, as in the app).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "logging.level.org.springframework.security=DEBUG",
        "logging.level.org.springframework.security.web.FilterChainProxy=INFO"})
@ExtendWith(OutputCaptureExtension.class)
class PreviewListenerTest {

    private static final String PREVIEW_ID = "abcdefghijklmnopqrs2";

    @LocalServerPort
    private int apiPort;

    @Autowired
    private PreviewListener previewListener;

    @Autowired
    private PreviewRegistry previewRegistry;

    @Autowired
    private PreviewAccessStore previewAccessStore;

    @Test
    void theTwoListenersAreSeparatePortsOnLoopback() throws Exception {
        assertTrue(previewListener.port() > 0);
        assertNotEquals(apiPort, previewListener.port());
        RawResponse unknownPreview = send(previewListener.port(), "GET", "/", "zzzzzzzzzzzzzzzzzzzz.preview.localhost", null);
        assertEquals(404, unknownPreview.status());
        assertEquals("text/html;charset=UTF-8", unknownPreview.header("content-type"));
    }

    @Test
    void apiRoutesNeverAnswerOnThePreviewListenerAndPreviewHostsNeverOnTheApiListener() throws Exception {
        // localhost:<preview port> is where a browser WOULD send the API's host-only session cookie: refused.
        RawResponse apiOnPreviewListener = send(previewListener.port(), "GET", "/api/v1/users/me", "localhost",
                "JSESSIONID=0123456789ABCDEF");
        assertEquals(404, apiOnPreviewListener.status());
        assertTrue(apiOnPreviewListener.body().contains("Preview not found"));
        assertTrue(apiOnPreviewListener.headers("set-cookie").isEmpty());

        RawResponse previewHostOnApi = send(apiPort, "GET", "/api/v1/users/me", PREVIEW_ID + ".preview.localhost", null);
        assertEquals(404, previewHostOnApi.status());
        assertTrue(previewHostOnApi.body().contains("Preview not found"));

        RawResponse apiOnApi = send(apiPort, "GET", "/api/v1/users/me", "localhost", null);
        assertFalse(apiOnApi.body().contains("Preview not found"), "the API itself still answers on its own port");
    }

    @Test
    void theTicketExchangeOnTheWireSetsOnlyTheHostOnlyPreviewCookie(CapturedOutput capturedOutput) throws Exception {
        PreviewGrant previewGrant = new PreviewGrant(PREVIEW_ID, 1L, 7L, "ws-wire0001", 2L, 5173);
        previewRegistry.findOrOpen("ws-wire0001", 5173, 3, () -> new OpenPreview(previewGrant, Instant.now()));
        try {
            String ticket = previewAccessStore.issueTicket(previewGrant);
            String host = PREVIEW_ID + ".preview.localhost:" + previewListener.port();

            RawResponse exchanged = send(previewListener.port(), "GET", PreviewOrigins.OPEN_PATH + "?ticket=" + ticket, host, null);
            assertEquals(303, exchanged.status());
            assertEquals("/", exchanged.header("location"));
            assertEquals(1, exchanged.headers("set-cookie").size(), "the preview cookie only, never JSESSIONID");
            String setCookie = exchanged.header("set-cookie");
            assertTrue(setCookie.matches("securedev_preview=[A-Za-z0-9_-]{43}; Max-Age=28800; Path=/; HttpOnly; SameSite=Lax"),
                    "exact header on the wire: host-only (no Domain), HttpOnly, Lax, 8 h");
            String cookie = setCookie.substring(0, setCookie.indexOf(';'));

            RawResponse withCookie = send(previewListener.port(), "GET", "/", host, cookie + "; JSESSIONID=0123456789ABCDEF");
            assertEquals(503, withCookie.status(), "Part 1: authorised, forwarding comes in Part 2");
            assertEquals("no-store", withCookie.header("cache-control"));
            assertEquals("no-referrer", withCookie.header("referrer-policy"));
            assertEquals("noindex, nofollow", withCookie.header("x-robots-tag"));
            assertTrue(withCookie.headers("set-cookie").isEmpty());

            assertEquals(404, send(previewListener.port(), "GET", PreviewOrigins.OPEN_PATH + "?ticket=" + ticket, host, null)
                    .status(), "single use");
            assertFalse(capturedOutput.getAll().contains(ticket), "ticket never logged");
            assertFalse(capturedOutput.getAll().contains(cookie.substring(cookie.indexOf('=') + 1)), "cookie never logged");
        } finally {
            previewRegistry.remove(PREVIEW_ID);
            previewAccessStore.revokePreview(PREVIEW_ID);
        }
    }

    // ---------- raw HTTP/1.1, so the Host header is exactly what a browser sends ----------

    private record RawResponse(int status, List<String> headerLines, String body) {
        String header(String name) {
            List<String> values = headers(name);
            return values.isEmpty() ? null : values.getFirst();
        }

        List<String> headers(String name) {
            List<String> values = new ArrayList<>();
            for (String headerLine : headerLines) {
                int colon = headerLine.indexOf(':');
                if (colon > 0 && headerLine.substring(0, colon).trim().toLowerCase(Locale.ROOT).equals(name)) {
                    values.add(headerLine.substring(colon + 1).trim());
                }
            }
            return values;
        }
    }

    private static RawResponse send(int port, String method, String pathAndQuery, String host, String cookie) throws IOException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(10_000);
            OutputStream outputStream = socket.getOutputStream();
            outputStream.write((method + " " + pathAndQuery + " HTTP/1.1\r\nHost: " + host + "\r\nConnection: close\r\n"
                    + (cookie == null ? "" : "Cookie: " + cookie + "\r\n") + "\r\n").getBytes(StandardCharsets.US_ASCII));
            outputStream.flush();
            InputStream inputStream = socket.getInputStream();
            ByteArrayOutputStream received = new ByteArrayOutputStream();
            inputStream.transferTo(received);
            String raw = received.toString(StandardCharsets.UTF_8);
            int headerEnd = raw.indexOf("\r\n\r\n");
            String[] headerLines = raw.substring(0, headerEnd).split("\r\n");
            int status = Integer.parseInt(headerLines[0].split(" ")[1]);
            return new RawResponse(status, List.of(headerLines).subList(1, headerLines.length), raw.substring(headerEnd + 4));
        }
    }
}
