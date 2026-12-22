package com.securedev.backend.preview;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Forwards one authorised preview-origin request through the preview gateway to the dev server: checks first
 * (fetch metadata, blocked paths, rate, service ports, body size), strips what must never reach the app, and adds
 * the preview origin's response headers. Never logs paths, queries, headers or bodies.
 */
@Component
public class PreviewForwarderImpl implements PreviewForwarder {

    private static final Logger LOGGER = LoggerFactory.getLogger(PreviewForwarderImpl.class);
    private static final Set<String> FORWARDED_METHODS = Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
    /** Never sent to the app: hop-by-hop, credentials, client-set proxy headers, SecureDev's own. */
    private static final Set<String> DROPPED_REQUEST_HEADERS = Set.of("host", "connection", "keep-alive",
            "proxy-connection", "te", "trailer", "transfer-encoding", "upgrade", "content-length", "expect",
            "authorization", "proxy-authorization", "forwarded", "x-real-ip", "cookie", "origin", "referer",
            "http2-settings");
    private static final Set<String> DROPPED_RESPONSE_HEADERS = Set.of("connection", "keep-alive", "proxy-connection",
            "te", "trailer", "transfer-encoding", "upgrade", "proxy-authenticate", "server", "date", "content-length",
            "cache-control", "expires", "pragma", "referrer-policy", "x-robots-tag", "set-cookie", "location");
    private static final int COPY_BUFFER_BYTES = 64 * 1024;

    private final PreviewService previewService;
    private final PreviewGateway previewGateway;
    private final PreviewOrigins previewOrigins;
    private final PreviewProperties previewProperties;
    private final PreviewWebSocketBridge previewWebSocketBridge;
    private final HttpClient httpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    public PreviewForwarderImpl(PreviewService previewService, PreviewGateway previewGateway,
                                PreviewOrigins previewOrigins, PreviewProperties previewProperties,
                                PreviewWebSocketBridge previewWebSocketBridge) {
        this.previewService = previewService;
        this.previewGateway = previewGateway;
        this.previewOrigins = previewOrigins;
        this.previewProperties = previewProperties;
        this.previewWebSocketBridge = previewWebSocketBridge;
    }

    @Override
    public void forward(HttpServletRequest request, HttpServletResponse response, OpenPreview openPreview) throws IOException {
        if (!PreviewRequestRules.isAllowedFetchSite(request.getMethod(), request.getHeader("Sec-Fetch-Site"),
                request.getHeader("Sec-Fetch-Mode")) || PreviewRequestRules.isBlockedPath(request.getRequestURI())) {
            PreviewPages.blocked(response);
            return;
        }
        if (!openPreview.tryAcquireRequest(previewProperties.requestsPerSecond(), previewProperties.requestBurst(),
                System.nanoTime())) {
            PreviewPages.tooManyRequests(response);
            return;
        }
        // The owner may have confirmed a service on this port since the preview opened.
        if (previewService.isProjectServicePort(openPreview)) {
            PreviewPages.blocked(response);
            return;
        }
        PreviewTarget previewTarget = openPreview.target();
        PreviewGatewayEndpoint previewGatewayEndpoint = previewGateway.endpoint().orElse(null);
        if (previewTarget == null || previewTarget.address() == null || previewGatewayEndpoint == null) {
            PreviewPages.unavailable(response);
            return;
        }
        previewService.recordPreviewRequest(openPreview);
        if ("websocket".equalsIgnoreCase(request.getHeader("Upgrade"))) {
            previewWebSocketBridge.bridge(request, response, openPreview, previewTarget, previewGatewayEndpoint);
            return;
        }
        if (!FORWARDED_METHODS.contains(request.getMethod())) {
            PreviewPages.methodNotAllowed(response);
            return;
        }
        long declaredLength = request.getContentLengthLong();
        if (declaredLength > previewProperties.maxRequestBodyBytes()) {
            PreviewPages.tooLarge(response);
            return;
        }
        forwardHttp(request, response, openPreview, previewTarget, previewGatewayEndpoint, declaredLength);
    }

    private void forwardHttp(HttpServletRequest request, HttpServletResponse response, OpenPreview openPreview,
                             PreviewTarget previewTarget, PreviewGatewayEndpoint previewGatewayEndpoint,
                             long declaredLength) throws IOException {
        HttpRequest.Builder upstreamRequest;
        try {
            upstreamRequest = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + previewGatewayEndpoint.hostPort()
                    + request.getRequestURI() + (request.getQueryString() == null ? "" : "?" + request.getQueryString())));
        } catch (IllegalArgumentException invalidUri) {
            PreviewPages.badRequest(response);
            return;
        }
        upstreamRequest.timeout(previewProperties.upstreamTimeout());
        copyRequestHeaders(request, upstreamRequest, openPreview);
        upstreamRequest.setHeader(PreviewGatewayImpl.KEY_HEADER, previewGatewayEndpoint.key());
        upstreamRequest.setHeader(PreviewGatewayImpl.TARGET_HEADER, previewTarget.hostAndPort());
        boolean hasBody = declaredLength > 0 || request.getHeader("Transfer-Encoding") != null;
        BodyLimitInputStream requestBody = hasBody
                ? new BodyLimitInputStream(request.getInputStream(), previewProperties.maxRequestBodyBytes()) : null;
        upstreamRequest.method(request.getMethod(), requestBody == null ? HttpRequest.BodyPublishers.noBody()
                : declaredLength > 0 ? HttpRequest.BodyPublishers.fromPublisher(
                        HttpRequest.BodyPublishers.ofInputStream(() -> requestBody), declaredLength)
                : HttpRequest.BodyPublishers.ofInputStream(() -> requestBody));

        HttpResponse<InputStream> upstreamResponse;
        try {
            upstreamResponse = httpClient.send(upstreamRequest.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (HttpTimeoutException timedOut) {
            PreviewPages.timedOut(response);
            return;
        } catch (IOException upstreamFailure) {
            if (requestBody != null && requestBody.limitExceeded()) {
                PreviewPages.tooLarge(response);
                return;
            }
            // The gateway itself is gone (not the dev server: that is a marked 502 below).
            previewGateway.restartIfGone();
            PreviewPages.unavailable(response);
            return;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            PreviewPages.unavailable(response);
            return;
        }
        try (InputStream upstreamBody = upstreamResponse.body()) {
            if (upstreamResponse.headers().firstValue("X-SecureDev-Preview-Upstream").isPresent()) {
                PreviewPages.notAnswering(response);
                return;
            }
            if (upstreamResponse.headers().firstValue("X-SecureDev-Preview-Refused").isPresent()) {
                LOGGER.warn("Preview gateway refused a request of {}", openPreview.workspaceId());
                PreviewPages.failed(response);
                return;
            }
            response.setStatus(upstreamResponse.statusCode());
            copyResponseHeaders(upstreamResponse, response, openPreview);
            upstreamResponse.headers().firstValueAsLong("Content-Length")
                    .ifPresent(contentLength -> response.setContentLengthLong(contentLength));
            if ("HEAD".equals(request.getMethod())) {
                return;
            }
            OutputStream browser = response.getOutputStream();
            byte[] buffer = new byte[COPY_BUFFER_BYTES];
            int read;
            while ((read = upstreamBody.read(buffer)) > 0) {
                browser.write(buffer, 0, read);
                previewService.recordPreviewBytesServed(openPreview, read);
            }
            browser.flush();
        }
    }

    private void copyRequestHeaders(HttpServletRequest request, HttpRequest.Builder upstreamRequest, OpenPreview openPreview) {
        String previewOrigin = previewOrigins.originOf(openPreview.previewId());
        String localOrigin = "http://localhost:" + openPreview.port();
        for (String headerName : Collections.list(request.getHeaderNames())) {
            String lowerCaseName = headerName.toLowerCase(Locale.ROOT);
            if (DROPPED_REQUEST_HEADERS.contains(lowerCaseName) || lowerCaseName.startsWith("x-forwarded-")
                    || lowerCaseName.startsWith("x-securedev-") || lowerCaseName.startsWith("sec-websocket-")) {
                continue;
            }
            for (String value : Collections.list(request.getHeaders(headerName))) {
                addHeaderIfValid(upstreamRequest, headerName, value);
            }
        }
        String appCookies = withoutSecureDevCookies(request.getHeader("Cookie"));
        if (appCookies != null) {
            addHeaderIfValid(upstreamRequest, "Cookie", appCookies);
        }
        // The dev server sees its own origin (its same-origin checks pass); a foreign Origin is never forwarded.
        if (previewOrigin.equals(request.getHeader("Origin"))) {
            upstreamRequest.setHeader("Origin", localOrigin);
        }
        String referer = request.getHeader("Referer");
        if (referer != null && referer.startsWith(previewOrigin + "/")) {
            addHeaderIfValid(upstreamRequest, "Referer", localOrigin + referer.substring(previewOrigin.length()));
        }
    }

    private void copyResponseHeaders(HttpResponse<InputStream> upstreamResponse, HttpServletResponse response,
                                     OpenPreview openPreview) {
        String previewHost = openPreview.previewId() + "." + previewProperties.hostSuffix();
        for (Map.Entry<String, List<String>> header : upstreamResponse.headers().map().entrySet()) {
            String lowerCaseName = header.getKey().toLowerCase(Locale.ROOT);
            if (lowerCaseName.startsWith(":") || DROPPED_RESPONSE_HEADERS.contains(lowerCaseName)
                    || lowerCaseName.startsWith("x-securedev-")) {
                continue;
            }
            header.getValue().forEach(value -> response.addHeader(header.getKey(), value));
        }
        for (String setCookie : upstreamResponse.headers().allValues("Set-Cookie")) {
            if (isSafeSetCookie(setCookie, previewHost)) {
                response.addHeader("Set-Cookie", setCookie);
            }
        }
        // A dev server's absolute redirect to its own localhost stays on the preview origin.
        upstreamResponse.headers().firstValue("Location").ifPresent(location -> {
            String localOrigin = "http://localhost:" + openPreview.port();
            response.setHeader("Location", location.startsWith(localOrigin + "/") || location.equals(localOrigin)
                    ? previewOrigins.originOf(openPreview.previewId()) + location.substring(localOrigin.length())
                    : location);
        });
        PreviewPages.securityHeaders(response);
        response.addHeader("Content-Security-Policy", "frame-ancestors 'none'");
    }

    /** The app's own cookies only: never SecureDev's session or the preview cookie. */
    static String withoutSecureDevCookies(String cookieHeader) {
        if (cookieHeader == null) {
            return null;
        }
        List<String> kept = new ArrayList<>();
        for (String pair : cookieHeader.split(";")) {
            String trimmed = pair.trim();
            String name = trimmed.contains("=") ? trimmed.substring(0, trimmed.indexOf('=')).trim() : trimmed;
            if (trimmed.isEmpty() || name.equals(PreviewOriginHandlerImpl.PREVIEW_COOKIE_NAME)
                    || name.equalsIgnoreCase("JSESSIONID") || name.equalsIgnoreCase("XSRF-TOKEN")) {
                continue;
            }
            kept.add(trimmed);
        }
        return kept.isEmpty() ? null : String.join("; ", kept);
    }

    /** No Domain wider than this preview host, and never the preview cookie's name. */
    static boolean isSafeSetCookie(String setCookie, String previewHost) {
        String[] parts = setCookie.split(";");
        String name = parts[0].contains("=") ? parts[0].substring(0, parts[0].indexOf('=')).trim() : parts[0].trim();
        if (name.equals(PreviewOriginHandlerImpl.PREVIEW_COOKIE_NAME) || name.equalsIgnoreCase("JSESSIONID")) {
            return false;
        }
        for (int index = 1; index < parts.length; index++) {
            String attribute = parts[index].trim();
            if (attribute.toLowerCase(Locale.ROOT).startsWith("domain=")) {
                String domain = attribute.substring("domain=".length()).trim().toLowerCase(Locale.ROOT);
                if (domain.startsWith(".")) {
                    domain = domain.substring(1);
                }
                if (!domain.equals(previewHost)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void addHeaderIfValid(HttpRequest.Builder upstreamRequest, String name, String value) {
        try {
            upstreamRequest.header(name, value);
        } catch (IllegalArgumentException restrictedOrInvalid) {
            // A header the HTTP client refuses (or an invalid value) is simply not forwarded.
        }
    }

    /** Fails the upload once more than {@code limit} bytes arrive (with or without a Content-Length). */
    static final class BodyLimitInputStream extends FilterInputStream {
        private final long limit;
        private long count;
        private volatile boolean limitExceeded;

        BodyLimitInputStream(InputStream inputStream, long limit) {
            super(inputStream);
            this.limit = limit;
        }

        boolean limitExceeded() {
            return limitExceeded;
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) {
                count(1);
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = super.read(buffer, offset, length);
            if (read > 0) {
                count(read);
            }
            return read;
        }

        private void count(long bytes) throws IOException {
            count += bytes;
            if (count > limit) {
                limitExceeded = true;
                throw new IOException("Request body too large");
            }
        }
    }
}
