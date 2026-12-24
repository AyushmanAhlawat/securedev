package com.securedev.backend.preview;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.http.Cookie;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** J2.3: over https the preview cookie is "__Host-" (Secure, Path=/, no Domain); only that name is read. */
class SecurePreviewCookieTest {

    @Test
    void overHttpsTheCookieIsHostPrefixedAndOnlyThatNameCounts() throws Exception {
        PreviewOrigins previewOrigins = mock(PreviewOrigins.class);
        PreviewService previewService = mock(PreviewService.class);
        when(previewOrigins.previewIdOf(anyString())).thenReturn(Optional.of("p1"));
        when(previewService.exchangeTicket("p1", "t")).thenReturn(Optional.of("cookie-value"));
        when(previewService.authorizeOriginRequest(anyString(), any())).thenReturn(PreviewAuthorization.notFound());
        PreviewOriginHandlerImpl handler = new PreviewOriginHandlerImpl(previewOrigins, previewService,
                properties(true), mock(PreviewForwarder.class));

        MockHttpServletRequest open = new MockHttpServletRequest("GET", PreviewOrigins.OPEN_PATH);
        open.setParameter("ticket", "t");
        MockHttpServletResponse opened = new MockHttpServletResponse();
        handler.handle(open, opened);
        String setCookie = opened.getHeader("Set-Cookie");
        assertTrue(setCookie.startsWith("__Host-securedev_preview=cookie-value;"), "prefixed");
        assertTrue(setCookie.contains("; Secure") && setCookie.contains("; Path=/") && setCookie.contains("HttpOnly"));
        assertFalse(setCookie.toLowerCase().contains("domain="));

        MockHttpServletRequest page = new MockHttpServletRequest("GET", "/");
        page.setCookies(new Cookie("securedev_preview", "planted"), new Cookie("__Host-securedev_preview", "real"));
        handler.handle(page, new MockHttpServletResponse());
        verify(previewService).authorizeOriginRequest("p1", List.of("real"));

        assertNull(PreviewForwarderImpl.withoutSecureDevCookies("__Host-securedev_preview=a; securedev_preview=b"),
                "neither name reaches the app");
        assertFalse(PreviewForwarderImpl.isSafeSetCookie("__Host-securedev_preview=x; Path=/; Secure", "p1.example-preview.net"),
                "the app can never set it");
    }

    @Test
    void locallyOverHttpThePlainNameStays() throws Exception {
        PreviewOrigins previewOrigins = mock(PreviewOrigins.class);
        PreviewService previewService = mock(PreviewService.class);
        when(previewOrigins.previewIdOf(anyString())).thenReturn(Optional.of("p1"));
        when(previewService.exchangeTicket("p1", "t")).thenReturn(Optional.of("v"));
        MockHttpServletRequest open = new MockHttpServletRequest("GET", PreviewOrigins.OPEN_PATH);
        open.setParameter("ticket", "t");
        MockHttpServletResponse opened = new MockHttpServletResponse();
        new PreviewOriginHandlerImpl(previewOrigins, previewService, properties(false), mock(PreviewForwarder.class))
                .handle(open, opened);
        // (The mock response re-renders Set-Cookie; the wire format is covered by PreviewListenerTest.)
        String setCookie = opened.getHeader("Set-Cookie");
        assertTrue(setCookie.startsWith("securedev_preview=v;"), setCookie);
        assertFalse(setCookie.contains("Secure"), "plain http locally");
    }

    private static PreviewProperties properties(boolean secure) {
        return new Binder(new MapConfigurationPropertySource(Map.of("securedev.preview.secure-cookie", String.valueOf(secure),
                "securedev.preview.public-scheme", secure ? "https" : "http")))
                .bindOrCreate("securedev.preview", PreviewProperties.class);
    }
}
