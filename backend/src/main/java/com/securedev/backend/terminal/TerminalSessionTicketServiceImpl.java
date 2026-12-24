package com.securedev.backend.terminal;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.sharedstate.SharedStateStore;
import com.securedev.backend.terminal.dto.TerminalSessionTicketResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Feature I: one-time terminal tickets. J3: kept in the shared store by SHA-256 of the ticket ("term-ticket:&lt;hash&gt;",
 * TTL = the ticket's lifetime), redeemed with GETDEL (single use across instances). A member's unused tickets are
 * discarded by raising their generation ("term-gen:&lt;company&gt;:&lt;user&gt;"): a ticket carries the generation it
 * was issued in.
 */
@Service
public class TerminalSessionTicketServiceImpl implements TerminalSessionTicketService {

    private static final int TICKET_RANDOM_BYTES = 32;
    /** 32 bytes → 43 base64url characters without padding. */
    private static final Pattern TICKET_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{43}$");
    private static final String TICKET_KEY = "term-ticket:";
    private static final String GENERATION_KEY = "term-gen:";
    private static final String ISSUED_KEY = "term-issued:";

    private final WorkspaceContainerService workspaceContainerService;
    private final TerminalProperties terminalProperties;
    private final CompanyContext companyContext;
    private final SharedStateStore sharedStateStore;
    private final SecureRandom secureRandom = new SecureRandom();

    public TerminalSessionTicketServiceImpl(WorkspaceContainerService workspaceContainerService,
                                            TerminalProperties terminalProperties,
                                            CompanyContext companyContext, SharedStateStore sharedStateStore) {
        this.companyContext = companyContext;
        this.workspaceContainerService = workspaceContainerService;
        this.terminalProperties = terminalProperties;
        this.sharedStateStore = sharedStateStore;
    }

    @Override
    public TerminalSessionTicketResponse issueTerminalSessionTicket(Long actingUserAccountId, String workspaceId) {
        RunningWorkspaceContainer runningWorkspaceContainer =
                workspaceContainerService.ensureTerminalContainerRunning(actingUserAccountId, workspaceId);
        Long companyId = companyContext.requireCompanyId();
        byte[] randomBytes = new byte[TICKET_RANDOM_BYTES];
        secureRandom.nextBytes(randomBytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        Duration lifetime = terminalProperties.ticketTimeToLive();
        sharedStateStore.put(TICKET_KEY + sha256Hex(ticket), String.join("|", String.valueOf(companyId),
                String.valueOf(actingUserAccountId), runningWorkspaceContainer.workspaceId(),
                String.valueOf(runningWorkspaceContainer.sharedProjectId()), generation(companyId, actingUserAccountId)), lifetime);
        sharedStateStore.increment(ISSUED_KEY + companyId + ":" + actingUserAccountId, lifetime);
        return new TerminalSessionTicketResponse(ticket, lifetime.toSeconds());
    }

    @Override
    public Optional<TerminalTicketGrant> redeemTerminalSessionTicket(String ticket) {
        if (ticket == null || !TICKET_PATTERN.matcher(ticket).matches()) {
            return Optional.empty();
        }
        // GETDEL makes it single use, even when two sockets (on two instances) race with the same ticket.
        return sharedStateStore.take(TICKET_KEY + sha256Hex(ticket)).flatMap(stored -> {
            String[] fields = stored.split("\\|", -1);
            Long companyId = Long.valueOf(fields[0]);
            Long userAccountId = Long.valueOf(fields[1]);
            if (!fields[4].equals(generation(companyId, userAccountId))) {
                return Optional.empty(); // discarded (member removed or lost write access)
            }
            return Optional.of(new TerminalTicketGrant(companyId, userAccountId, fields[2], Long.valueOf(fields[3])));
        });
    }

    /** @return how many tickets this member was given within one ticket lifetime (all of them stop working) */
    @Override
    public int discardTicketsOfUser(Long companyId, Long userAccountId) {
        sharedStateStore.increment(GENERATION_KEY + companyId + ":" + userAccountId, terminalProperties.ticketTimeToLive());
        return sharedStateStore.take(ISSUED_KEY + companyId + ":" + userAccountId).map(Integer::parseInt).orElse(0);
    }

    private String generation(Long companyId, Long userAccountId) {
        return sharedStateStore.get(GENERATION_KEY + companyId + ":" + userAccountId).orElse("0");
    }

    private static String sha256Hex(String ticket) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(ticket.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is not available", impossible);
        }
    }
}
