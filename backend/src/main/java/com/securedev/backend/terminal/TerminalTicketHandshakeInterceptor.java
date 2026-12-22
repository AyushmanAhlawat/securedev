package com.securedev.backend.terminal;

import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;
import java.util.Optional;

/**
 * The ticket is the only authentication of the terminal WebSocket: no valid, unused, unexpired ticket → 401
 * and no upgrade. Runs AFTER Spring's origin check, so a foreign page cannot even burn a ticket.
 */
@Component
public class TerminalTicketHandshakeInterceptor implements HandshakeInterceptor {

    private final TerminalSessionTicketService terminalSessionTicketService;

    public TerminalTicketHandshakeInterceptor(TerminalSessionTicketService terminalSessionTicketService) {
        this.terminalSessionTicketService = terminalSessionTicketService;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler webSocketHandler, Map<String, Object> attributes) {
        String ticket = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("ticket");
        Optional<TerminalTicketGrant> terminalTicketGrant = terminalSessionTicketService.redeemTerminalSessionTicket(ticket);
        if (terminalTicketGrant.isEmpty()) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        attributes.put(WorkspaceTerminalWebSocketHandler.TICKET_GRANT_ATTRIBUTE, terminalTicketGrant.get());
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler webSocketHandler, Exception handshakeFailure) {
        // Nothing to do.
    }
}
