package com.securedev.backend.preview;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The preview origin: a one-time ticket becomes the preview cookie; requests with a valid cookie for THIS preview
 * host are served; everything else gets a fixed page. SecureDev's session is never looked at here.
 */
@Component
public class PreviewOriginHandlerImpl implements PreviewOriginHandler {

    static final String PREVIEW_COOKIE_NAME = "securedev_preview";
    /** J2.3: over https the browser enforces Secure, Path=/ and no Domain for this name (no subdomain can set it). */
    static final String SECURE_PREVIEW_COOKIE_NAME = "__Host-securedev_preview";
    private static final Logger LOGGER = LoggerFactory.getLogger(PreviewOriginHandlerImpl.class);

    private final PreviewOrigins previewOrigins;
    private final PreviewService previewService;
    private final PreviewProperties previewProperties;
    private final PreviewForwarder previewForwarder;

    public PreviewOriginHandlerImpl(PreviewOrigins previewOrigins, PreviewService previewService,
                                    PreviewProperties previewProperties, PreviewForwarder previewForwarder) {
        this.previewOrigins = previewOrigins;
        this.previewService = previewService;
        this.previewProperties = previewProperties;
        this.previewForwarder = previewForwarder;
    }

    @Override
    public void handle(HttpServletRequest httpServletRequest, HttpServletResponse httpServletResponse) throws IOException {
        try {
            if (httpServletRequest.getDispatcherType() == DispatcherType.ERROR) {
                PreviewPages.failed(httpServletResponse);
                return;
            }
            Optional<String> previewId = previewOrigins.previewIdOf(httpServletRequest.getServerName());
            if (previewId.isEmpty()) {
                PreviewPages.notFound(httpServletResponse);
                return;
            }
            if (PreviewOrigins.OPEN_PATH.equals(httpServletRequest.getRequestURI())) {
                exchangeTicket(previewId.get(), httpServletRequest, httpServletResponse);
                return;
            }
            PreviewAuthorization previewAuthorization =
                    previewService.authorizeOriginRequest(previewId.get(), previewCookieValues(httpServletRequest, cookieName()));
            switch (previewAuthorization.outcome()) {
                case NOT_FOUND -> PreviewPages.notFound(httpServletResponse);
                case TURNED_OFF -> PreviewPages.turnedOff(httpServletResponse);
                case ALLOWED -> previewForwarder.forward(httpServletRequest, httpServletResponse,
                        previewAuthorization.openPreview());
            }
        } catch (RuntimeException unexpected) {
            // Fixed text only: never the host, path, query (ticket) or headers.
            LOGGER.warn("Preview request failed: {}", unexpected.getClass().getSimpleName());
            PreviewPages.failed(httpServletResponse);
        }
    }

    private void exchangeTicket(String previewId, HttpServletRequest httpServletRequest,
                                HttpServletResponse httpServletResponse) throws IOException {
        if (!"GET".equals(httpServletRequest.getMethod())) {
            PreviewPages.notFound(httpServletResponse);
            return;
        }
        Optional<String> cookieValue = previewService.exchangeTicket(previewId, httpServletRequest.getParameter("ticket"));
        if (cookieValue.isEmpty()) {
            PreviewPages.notFound(httpServletResponse);
            return;
        }
        httpServletResponse.setStatus(HttpServletResponse.SC_SEE_OTHER);
        PreviewPages.securityHeaders(httpServletResponse);
        // Host-only (no Domain): sent to this preview host only, never to the API or another preview.
        httpServletResponse.addHeader("Set-Cookie", cookieName() + "=" + cookieValue.get()
                + "; Max-Age=" + previewProperties.cookieMaxAge().toSeconds() + "; Path=/; HttpOnly; SameSite=Lax"
                + (previewProperties.secureCookie() ? "; Secure" : ""));
        // The ticket leaves the address bar at once.
        httpServletResponse.setHeader("Location", "/");
        httpServletResponse.setContentLength(0);
    }

    private String cookieName() {
        return previewProperties.secureCookie() ? SECURE_PREVIEW_COOKIE_NAME : PREVIEW_COOKIE_NAME;
    }

    /** Either name: never forwarded to the app, never set by it. */
    static boolean isPreviewCookie(String name) {
        return PREVIEW_COOKIE_NAME.equals(name) || SECURE_PREVIEW_COOKIE_NAME.equals(name);
    }

    private static List<String> previewCookieValues(HttpServletRequest httpServletRequest, String cookieName) {
        List<String> values = new ArrayList<>();
        Cookie[] cookies = httpServletRequest.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (cookieName.equals(cookie.getName())) {
                    values.add(cookie.getValue());
                }
            }
        }
        return values;
    }
}
