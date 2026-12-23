package com.securedev.backend.terminal;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.terminal.dto.TerminalSessionTicketResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

@Service
public class TerminalSessionTicketServiceImpl implements TerminalSessionTicketService {

    private static final int TICKET_RANDOM_BYTES = 32;
    /** 32 bytes → 43 base64url characters without padding. */
    private static final Pattern TICKET_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{43}$");
    private static final int MAX_OUTSTANDING_TICKETS = 10_000;

    private final WorkspaceContainerService workspaceContainerService;
    private final TerminalProperties terminalProperties;
    private final Clock clock;
    private final CompanyContext companyContext;
    private final SecureRandom secureRandom = new SecureRandom();
    /** SHA-256 (hex) of the ticket → what it allows. The ticket itself is never kept. */
    private final Map<String, OutstandingTicket> outstandingTicketsByHash = new ConcurrentHashMap<>();

    @Autowired
    public TerminalSessionTicketServiceImpl(WorkspaceContainerService workspaceContainerService,
                                            TerminalProperties terminalProperties,
                                            CompanyContext companyContext) {
        this(workspaceContainerService, terminalProperties, Clock.systemUTC(), companyContext);
    }

    TerminalSessionTicketServiceImpl(WorkspaceContainerService workspaceContainerService,
                                     TerminalProperties terminalProperties, Clock clock, CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.workspaceContainerService = workspaceContainerService;
        this.terminalProperties = terminalProperties;
        this.clock = clock;
    }

    @Override
    public TerminalSessionTicketResponse issueTerminalSessionTicket(Long actingUserAccountId, String workspaceId) {
        RunningWorkspaceContainer runningWorkspaceContainer =
                workspaceContainerService.ensureTerminalContainerRunning(actingUserAccountId, workspaceId);
        removeExpiredTickets();
        if (outstandingTicketsByHash.size() >= MAX_OUTSTANDING_TICKETS) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many terminal requests. Please try again.");
        }
        byte[] randomBytes = new byte[TICKET_RANDOM_BYTES];
        secureRandom.nextBytes(randomBytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        Instant expiresAt = clock.instant().plus(terminalProperties.ticketTimeToLive());
        outstandingTicketsByHash.put(sha256Hex(ticket), new OutstandingTicket(new TerminalTicketGrant(
                companyContext.requireCompanyId(), actingUserAccountId, runningWorkspaceContainer.workspaceId(), runningWorkspaceContainer.sharedProjectId()),
                expiresAt));
        return new TerminalSessionTicketResponse(ticket, terminalProperties.ticketTimeToLive().toSeconds());
    }

    @Override
    public Optional<TerminalTicketGrant> redeemTerminalSessionTicket(String ticket) {
        if (ticket == null || !TICKET_PATTERN.matcher(ticket).matches()) {
            return Optional.empty();
        }
        // remove() makes it single use, even when two sockets race with the same ticket.
        OutstandingTicket outstandingTicket = outstandingTicketsByHash.remove(sha256Hex(ticket));
        if (outstandingTicket == null || !clock.instant().isBefore(outstandingTicket.expiresAt())) {
            return Optional.empty();
        }
        return Optional.of(outstandingTicket.terminalTicketGrant());
    }

    private void removeExpiredTickets() {
        Instant now = clock.instant();
        outstandingTicketsByHash.values().removeIf(outstandingTicket -> !now.isBefore(outstandingTicket.expiresAt()));
    }

    private static String sha256Hex(String ticket) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(ticket.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is not available", impossible);
        }
    }

    @Override
    public int discardTicketsOfUser(Long companyId, Long userAccountId) {
        int before = outstandingTicketsByHash.size();
        outstandingTicketsByHash.values().removeIf(outstandingTicket ->
                outstandingTicket.terminalTicketGrant().companyId().equals(companyId)
                        && outstandingTicket.terminalTicketGrant().userAccountId().equals(userAccountId));
        return before - outstandingTicketsByHash.size();
    }

    private record OutstandingTicket(TerminalTicketGrant terminalTicketGrant, Instant expiresAt) {
    }
}
