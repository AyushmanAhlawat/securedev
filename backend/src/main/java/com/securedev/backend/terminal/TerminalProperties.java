package com.securedev.backend.terminal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * Browser terminal settings, from {@code securedev.terminal.*} in application.properties.
 *
 * @param allowedOrigins     browser origins allowed to open the terminal WebSocket (exact match)
 * @param ticketTimeToLive   a terminal ticket must be used within this time (and only once)
 * @param maxFrameBytes      largest WebSocket message accepted in either direction (bigger → connection closed)
 * @param sessionIdleTimeout a terminal with no input or output for this long is closed
 */
@ConfigurationProperties(prefix = "securedev.terminal")
public record TerminalProperties(
        List<String> allowedOrigins,
        @DefaultValue("30s") Duration ticketTimeToLive,
        @DefaultValue("65536") int maxFrameBytes,
        @DefaultValue("30m") Duration sessionIdleTimeout
) {

    public TerminalProperties {
        allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
    }
}
