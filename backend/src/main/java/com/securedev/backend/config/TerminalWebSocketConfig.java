package com.securedev.backend.config;

import com.securedev.backend.terminal.TerminalProperties;
import com.securedev.backend.terminal.TerminalTicketHandshakeInterceptor;
import com.securedev.backend.terminal.WorkspaceTerminalWebSocketHandler;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.support.OriginHandshakeInterceptor;

/** The browser terminal WebSocket: allowed origins from config, then a one-time ticket (no cookie auth). */
@Configuration
@EnableWebSocket
public class TerminalWebSocketConfig implements WebSocketConfigurer {

    /** Exactly this path is open in SecurityConfig: the ticket is the authentication. */
    public static final String TERMINAL_WEBSOCKET_PATH = "/api/v1/terminal/ws";

    private final WorkspaceTerminalWebSocketHandler workspaceTerminalWebSocketHandler;
    private final TerminalTicketHandshakeInterceptor terminalTicketHandshakeInterceptor;
    private final TerminalProperties terminalProperties;

    public TerminalWebSocketConfig(WorkspaceTerminalWebSocketHandler workspaceTerminalWebSocketHandler,
                                   TerminalTicketHandshakeInterceptor terminalTicketHandshakeInterceptor,
                                   TerminalProperties terminalProperties) {
        this.workspaceTerminalWebSocketHandler = workspaceTerminalWebSocketHandler;
        this.terminalTicketHandshakeInterceptor = terminalTicketHandshakeInterceptor;
        this.terminalProperties = terminalProperties;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry webSocketHandlerRegistry) {
        // Origin check FIRST and explicitly: Spring's own check (from setAllowedOrigins, same list) runs only
        // after our interceptors, which would let a foreign page burn a valid ticket.
        webSocketHandlerRegistry.addHandler(workspaceTerminalWebSocketHandler, TERMINAL_WEBSOCKET_PATH)
                .addInterceptors(new OriginHandshakeInterceptor(terminalProperties.allowedOrigins()),
                        terminalTicketHandshakeInterceptor)
                .setAllowedOrigins(terminalProperties.allowedOrigins().toArray(String[]::new));
    }
}
