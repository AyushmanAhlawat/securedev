package com.securedev.backend.web;

import jakarta.servlet.ServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** J2.4: the client address and scheme are taken from the proxy's headers only when the proxy itself connects. */
class ClientAddressFilterTest {

    private final ClientAddressFilter filter = new ClientAddressFilter(List.of("127.0.0.1", "::1"));

    @Test
    void fromTheProxyTheRightMostUntrustedAddressIsTheClient() throws Exception {
        ServletRequest seen = run(filter, "127.0.0.1", "https", "203.0.113.7");
        assertEquals("203.0.113.7", seen.getRemoteAddr());
        assertTrue(seen.isSecure());
        assertEquals("https", seen.getScheme());

        // A client sends its own X-Forwarded-For: the proxy appends what it saw; the forged left part is ignored.
        assertEquals("198.51.100.9", run(filter, "127.0.0.1", "https", "1.2.3.4, 198.51.100.9").getRemoteAddr());
        assertEquals("198.51.100.9", run(filter, "0:0:0:0:0:0:0:1", null, "1.2.3.4, 198.51.100.9, ::1").getRemoteAddr(),
                "trusted hops are skipped, IPv6 written in any form");
        assertEquals("2001:db8:0:0:0:0:0:5", run(filter, "127.0.0.1", null, "2001:db8::5").getRemoteAddr());
    }

    @Test
    void fromAnyoneElseTheHeadersAreIgnored() throws Exception {
        ServletRequest direct = run(filter, "203.0.113.7", "https", "10.0.0.1");
        assertEquals("203.0.113.7", direct.getRemoteAddr());
        assertFalse(direct.isSecure());

        ServletRequest unconfigured = run(new ClientAddressFilter(List.of()), "127.0.0.1", "https", "10.0.0.1");
        assertEquals("127.0.0.1", unconfigured.getRemoteAddr(), "development: no proxy is trusted");
    }

    @Test
    void anUnusableHeaderFallsBackToTheProxyNeverToAName() throws Exception {
        assertEquals("127.0.0.1", run(filter, "127.0.0.1", null, "evil.example.com").getRemoteAddr());
        assertEquals("127.0.0.1", run(filter, "127.0.0.1", null, "203.0.113.7, unknown").getRemoteAddr());
        assertEquals("127.0.0.1", run(filter, "127.0.0.1", null, "").getRemoteAddr());
        assertEquals("127.0.0.1", run(filter, "127.0.0.1", null, null).getRemoteAddr());
        assertFalse(run(filter, "127.0.0.1", "http", "203.0.113.7").isSecure());
    }

    @Test
    void onlyAddressesCanBeTrusted() {
        assertThrows(IllegalArgumentException.class, () -> new WebProperties(List.of(), List.of("proxy.local"), true));
        assertThrows(IllegalArgumentException.class, () -> new WebProperties(List.of(), List.of("10.0.0.0/8"), true));
        assertEquals(List.of("127.0.0.1"), new WebProperties(List.of(), List.of(" 127.0.0.1 ", ""), true).trustedProxies());
    }

    private static ServletRequest run(ClientAddressFilter filter, String remoteAddress, String proto, String forwardedFor)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/csrf");
        request.setRemoteAddr(remoteAddress);
        if (proto != null) {
            request.addHeader("X-Forwarded-Proto", proto);
        }
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        return chain.getRequest();
    }
}
