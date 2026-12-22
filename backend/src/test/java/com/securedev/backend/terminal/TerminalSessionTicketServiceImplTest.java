package com.securedev.backend.terminal;

import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.terminal.dto.TerminalSessionTicketResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Feature I (I.6): tickets are random, single use, short-lived, bound to user + workspace, stored only hashed. */
class TerminalSessionTicketServiceImplTest {

    private final Long companyId = 1L;

    private static final Long USER_ACCOUNT_ID = 7L;
    private static final String WORKSPACE_ID = "ws-tick1234";

    private final WorkspaceContainerService workspaceContainerService = mock(WorkspaceContainerService.class);
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-19T10:00:00Z"));
    private TerminalSessionTicketService terminalSessionTicketService;

    @BeforeEach
    void setUp() {
        when(workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, WORKSPACE_ID))
                .thenReturn(new RunningWorkspaceContainer(WORKSPACE_ID, "container-1", 2L));
        terminalSessionTicketService = new TerminalSessionTicketServiceImpl(workspaceContainerService,
                new TerminalProperties(List.of(), Duration.ofSeconds(30), 65536, Duration.ofMinutes(30)), clock, TestCompanies.fixedContext(companyId));
    }

    @Test
    void ticketIsBoundToUserAndWorkspaceAndWorksOnce() {
        TerminalSessionTicketResponse ticketResponse =
                terminalSessionTicketService.issueTerminalSessionTicket(USER_ACCOUNT_ID, WORKSPACE_ID);

        assertEquals(30, ticketResponse.expiresInSeconds());
        assertTrue(ticketResponse.ticket().matches("[A-Za-z0-9_-]{43}"), "32 random bytes, base64url");
        assertEquals(Optional.of(new TerminalTicketGrant(companyId, USER_ACCOUNT_ID, WORKSPACE_ID, 2L)),
                terminalSessionTicketService.redeemTerminalSessionTicket(ticketResponse.ticket()));
        assertTrue(terminalSessionTicketService.redeemTerminalSessionTicket(ticketResponse.ticket()).isEmpty(),
                "second use fails");
    }

    @Test
    void ticketsAreUniqueAndOnlyTheirHashIsKept() {
        String firstTicket = terminalSessionTicketService.issueTerminalSessionTicket(USER_ACCOUNT_ID, WORKSPACE_ID).ticket();
        String secondTicket = terminalSessionTicketService.issueTerminalSessionTicket(USER_ACCOUNT_ID, WORKSPACE_ID).ticket();

        assertFalse(firstTicket.equals(secondTicket));
        Map<?, ?> outstandingTickets = (Map<?, ?>) ReflectionTestUtils.getField(
                terminalSessionTicketService, "outstandingTicketsByHash");
        assertEquals(2, outstandingTickets.size());
        outstandingTickets.keySet().forEach(key -> {
            assertTrue(key.toString().matches("[0-9a-f]{64}"), "SHA-256 hex only");
            assertFalse(key.equals(firstTicket) || key.equals(secondTicket));
        });
        assertFalse(outstandingTickets.values().toString().contains(firstTicket));
    }

    @Test
    void expiredUnknownAndMalformedTicketsFail() {
        String ticket = terminalSessionTicketService.issueTerminalSessionTicket(USER_ACCOUNT_ID, WORKSPACE_ID).ticket();
        clock.advance(Duration.ofSeconds(30));
        assertTrue(terminalSessionTicketService.redeemTerminalSessionTicket(ticket).isEmpty(), "expired at 30 s");

        for (String badTicket : new String[]{null, "", "x", "A".repeat(43), "A".repeat(42) + "!", "A".repeat(44)}) {
            assertTrue(terminalSessionTicketService.redeemTerminalSessionTicket(badTicket).isEmpty());
        }
    }

    @Test
    void sameChecksAsEnsureRunningIncluding409ToolchainNotReady() {
        when(workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, "ws-notready"))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Toolchain not ready"));
        when(workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, "ws-someone"))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found"));

        ResponseStatusException notReady = assertThrows(ResponseStatusException.class,
                () -> terminalSessionTicketService.issueTerminalSessionTicket(USER_ACCOUNT_ID, "ws-notready"));
        assertEquals(HttpStatus.CONFLICT, notReady.getStatusCode());
        assertEquals("Toolchain not ready", notReady.getReason());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> terminalSessionTicketService.issueTerminalSessionTicket(USER_ACCOUNT_ID, "ws-someone"))
                .getStatusCode());
    }

    private static final class MutableClock extends Clock {

        private Instant currentInstant;

        MutableClock(Instant startInstant) {
            this.currentInstant = startInstant;
        }

        void advance(Duration duration) {
            currentInstant = currentInstant.plus(duration);
        }

        @Override
        public Instant instant() {
            return currentInstant;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
