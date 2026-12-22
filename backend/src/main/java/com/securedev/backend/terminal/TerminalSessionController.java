package com.securedev.backend.terminal;

import com.securedev.backend.terminal.dto.TerminalSessionTicketResponse;
import com.securedev.backend.user.CurrentUserProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Hands out a one-time ticket for the terminal WebSocket of the caller's own workspace. */
@RestController
public class TerminalSessionController {

    private final TerminalSessionTicketService terminalSessionTicketService;
    private final CurrentUserProvider currentUserProvider;

    public TerminalSessionController(TerminalSessionTicketService terminalSessionTicketService,
                                     CurrentUserProvider currentUserProvider) {
        this.terminalSessionTicketService = terminalSessionTicketService;
        this.currentUserProvider = currentUserProvider;
    }

    /** 201 {"ticket": "...", "expiresInSeconds": 30}; never cached. */
    @PostMapping("/api/v1/workspaces/{workspaceId}/terminal-sessions")
    public ResponseEntity<TerminalSessionTicketResponse> createTerminalSessionTicket(@PathVariable String workspaceId) {
        TerminalSessionTicketResponse ticketResponse = terminalSessionTicketService.issueTerminalSessionTicket(
                currentUserProvider.getCurrentUserAccountId(), workspaceId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .body(ticketResponse);
    }
}
