package com.securedev.backend.preview;

import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** The preview origin's own fixed answers: same text every time, never request details. */
final class PreviewPages {

    private PreviewPages() {
    }

    static void notFound(HttpServletResponse response) throws IOException {
        write(response, 404, "Preview not found",
                "This preview does not exist or has ended. Open it again from SecureDev.");
    }

    static void turnedOff(HttpServletResponse response) throws IOException {
        write(response, 403, "Preview turned off", "App preview is turned off for this project.");
    }

    static void blocked(HttpServletResponse response) throws IOException {
        write(response, 403, "Not allowed", "This request is not allowed in a SecureDev preview.");
    }

    static void tooManyRequests(HttpServletResponse response) throws IOException {
        write(response, 429, "Too many requests", "This preview is getting too many requests. Slow down and reload.");
    }

    static void tooLarge(HttpServletResponse response) throws IOException {
        write(response, 413, "Request too large", "The request body is larger than a preview accepts.");
    }

    static void notAnswering(HttpServletResponse response) throws IOException {
        write(response, 502, "Dev server not answering",
                "Nothing answers on this port in the workspace. Start the dev server (on 0.0.0.0) and reload.");
    }

    static void timedOut(HttpServletResponse response) throws IOException {
        write(response, 504, "Dev server too slow", "The dev server did not answer in time.");
    }

    static void methodNotAllowed(HttpServletResponse response) throws IOException {
        write(response, 405, "Method not allowed", "This request method is not forwarded to a preview.");
    }

    static void badRequest(HttpServletResponse response) throws IOException {
        write(response, 400, "Bad request", "This request cannot be forwarded.");
    }

    static void unavailable(HttpServletResponse response) throws IOException {
        write(response, 503, "Preview unavailable", "The preview cannot be reached right now. Try again shortly.");
    }

    static void failed(HttpServletResponse response) throws IOException {
        write(response, 502, "Preview error", "The preview could not be served.");
    }

    /** Headers on EVERY preview-origin response (forwarded ones too). */
    static void securityHeaders(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Robots-Tag", "noindex, nofollow");
        response.setHeader("Referrer-Policy", "no-referrer");
    }

    private static void write(HttpServletResponse response, int status, String title, String message) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        response.reset();
        response.setStatus(status);
        securityHeaders(response);
        response.setHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setContentType("text/html;charset=UTF-8");
        byte[] body = ("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>" + title
                + "</title><style>body{font-family:system-ui,sans-serif;margin:3rem;color:#222}</style></head><body><h1>"
                + title + "</h1><p>" + message + "</p></body></html>").getBytes(StandardCharsets.UTF_8);
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
    }
}
