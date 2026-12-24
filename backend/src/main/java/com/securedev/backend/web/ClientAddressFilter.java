package com.securedev.backend.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * J2.4: the real client address behind the TLS proxy, for rate limits, lockout, sessions and audits (all read
 * {@code getRemoteAddr()}). Only when the connection comes from a configured proxy address: X-Forwarded-For is read
 * from the right, skipping trusted proxies, and the first other address is the client (a client cannot forge its way
 * past the proxy, which appends the address it saw). X-Forwarded-Proto then sets the scheme. From anyone else both
 * headers are ignored.
 */
public class ClientAddressFilter extends OncePerRequestFilter {

    /** Digits, hex, dots and colons only: InetAddress then parses a literal and never looks up a name. */
    private static final Pattern IP_LITERAL = Pattern.compile("^[0-9A-Fa-f.:]{2,45}$");

    private final Set<String> trustedProxies;

    public ClientAddressFilter(List<String> trustedProxies) {
        this.trustedProxies = trustedProxies.stream().map(proxy -> ipLiteral(proxy).orElseThrow())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (trustedProxies.isEmpty() || !isTrusted(request.getRemoteAddr())) {
            filterChain.doFilter(request, response);
            return;
        }
        String clientAddress = clientAddress(request.getRemoteAddr(),
                Collections.list(request.getHeaders("X-Forwarded-For")));
        String forwardedProto = request.getHeader("X-Forwarded-Proto");
        boolean secure = forwardedProto == null ? request.isSecure() : "https".equalsIgnoreCase(forwardedProto.trim());
        filterChain.doFilter(new HttpServletRequestWrapper(request) {
            @Override
            public String getRemoteAddr() {
                return clientAddress;
            }

            @Override
            public String getRemoteHost() {
                return clientAddress;
            }

            @Override
            public boolean isSecure() {
                return secure;
            }

            @Override
            public String getScheme() {
                return secure ? "https" : "http";
            }
        }, response);
    }

    /** The right-most address in the chain that is not a trusted proxy; the proxy itself when the header is unusable. */
    String clientAddress(String proxyAddress, List<String> forwardedForHeaders) {
        List<String> chain = new ArrayList<>();
        forwardedForHeaders.forEach(header -> {
            for (String part : header.split(",")) {
                chain.add(part.trim());
            }
        });
        for (int index = chain.size() - 1; index >= 0; index--) {
            Optional<String> address = ipLiteral(chain.get(index));
            if (address.isEmpty()) {
                return proxyAddress; // garbage after the proxy's own entry: trust nothing to the left of it
            }
            if (!trustedProxies.contains(address.get())) {
                return address.get();
            }
        }
        return proxyAddress;
    }

    private boolean isTrusted(String remoteAddress) {
        return ipLiteral(remoteAddress).map(trustedProxies::contains).orElse(false);
    }

    /** The normalised form of an IP literal (so ::1 and 0:0:0:0:0:0:0:1 match), or empty. */
    static Optional<String> ipLiteral(String text) {
        if (text == null || !IP_LITERAL.matcher(text).matches() || !(text.contains(".") || text.contains(":"))) {
            return Optional.empty();
        }
        try {
            return Optional.of(InetAddress.getByName(text).getHostAddress());
        } catch (UnknownHostException | IllegalArgumentException notAnAddress) {
            return Optional.empty();
        }
    }
}
