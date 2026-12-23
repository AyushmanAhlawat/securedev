package com.securedev.backend.terminal;

import com.securedev.backend.terminal.dto.TerminalSessionTicketResponse;

import java.util.Optional;

/**
 * Short-lived, single-use tickets for the terminal WebSocket: the browser asks for one over the signed-in
 * REST API, then presents it once when opening the socket, so a leaked socket URL is useless afterwards.
 * Only a SHA-256 of each ticket is kept, in memory; the ticket itself is never stored or logged.
 */
public interface TerminalSessionTicketService {

    /**
     * Same checks as "ensure running" (own workspace, member, project ACTIVE, workspace READY, toolchain
     * ready), and starts the container so the terminal opens fast.
     *
     * @throws org.springframework.web.server.ResponseStatusException 404 / 409 / 503 as for ensure-running,
     *         429 if too many tickets are outstanding
     */
    TerminalSessionTicketResponse issueTerminalSessionTicket(Long actingUserAccountId, String workspaceId);

    /** Single use: a second call with the same ticket, an expired or unknown ticket all give empty. */
    Optional<TerminalTicketGrant> redeemTerminalSessionTicket(String ticket);

    /** Feature O3 (O3-G4): unused tickets of this member stop working (removal, loss of write access). */
    int discardTicketsOfUser(Long companyId, Long userAccountId);
}
