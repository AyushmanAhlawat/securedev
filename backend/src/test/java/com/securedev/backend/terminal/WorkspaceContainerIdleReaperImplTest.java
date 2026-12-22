package com.securedev.backend.terminal;

import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Feature I (I.8): only containers with no open terminal are stopped; idle terminals are closed. */
class WorkspaceContainerIdleReaperImplTest {

    private final Long companyId = 1L;

    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");

    private final WorkspaceContainerService workspaceContainerService = mock(WorkspaceContainerService.class);
    private final TerminalSessionRegistry terminalSessionRegistry = new TerminalSessionRegistryImpl(
            new WorkspaceRuntimeProperties("unix:///var/run/docker.sock", "b", "t", 1.0, 1L, 1, Duration.ofMinutes(30), 3,
                    "workspaces", "caches", "toolchain-store", List.of()));
    private final WorkspaceContainerIdleReaper workspaceContainerIdleReaper = new WorkspaceContainerIdleReaperImpl(
            workspaceContainerService, terminalSessionRegistry, Duration.ofMinutes(30), Duration.ofMinutes(30),
            Clock.fixed(NOW, ZoneOffset.UTC), TestCompanies.fixedContext(companyId));

    @Test
    void stopsOnlyIdleContainersWithoutOpenTerminals() {
        List<String> closedTerminals = new ArrayList<>();
        terminalSessionRegistry.tryOpenTerminalSession("session-1", new TerminalTicketGrant(companyId, 1L, "ws-busy1234", 2L),
                (closeCode, safeReason) -> closedTerminals.add(closeCode + " " + safeReason));
        when(workspaceContainerService.findRunningWorkspaceIdsIdleSince(NOW.minus(Duration.ofMinutes(30))))
                .thenReturn(List.of(new CompanyWorkspaceId(companyId, "ws-idle1234"),
                        new CompanyWorkspaceId(companyId, "ws-busy1234")));
        when(workspaceContainerService.removeOrphanedWorkspaceContainers()).thenReturn(1);

        WorkspaceContainerIdleReaper.IdleReapResult idleReapResult =
                workspaceContainerIdleReaper.reapIdleWorkspaceContainers();

        verify(workspaceContainerService).stopWorkspaceContainer("ws-idle1234", "stopped after idle timeout");
        verify(workspaceContainerService, never()).stopWorkspaceContainer(org.mockito.ArgumentMatchers.eq("ws-busy1234"), anyString());
        assertEquals(new WorkspaceContainerIdleReaper.IdleReapResult(0, 1, 1, 0, 0), idleReapResult);
        verify(workspaceContainerService).forgetContainersRemovedOutsideSecureDev();
        assertEquals(List.of(), closedTerminals, "the terminal was just opened: not idle");
    }

    @Test
    void closesTerminalsIdleForTheTimeout() {
        List<String> closedTerminals = new ArrayList<>();
        terminalSessionRegistry.tryOpenTerminalSession("session-old", new TerminalTicketGrant(companyId, 1L, "ws-old12345", 2L),
                (closeCode, safeReason) -> closedTerminals.add(closeCode + " " + safeReason));
        when(workspaceContainerService.findRunningWorkspaceIdsIdleSince(any())).thenReturn(List.of());

        // A reaper whose clock is 31 minutes ahead sees the terminal as idle.
        WorkspaceContainerIdleReaper laterReaper = new WorkspaceContainerIdleReaperImpl(workspaceContainerService,
                terminalSessionRegistry, Duration.ofMinutes(30), Duration.ofMinutes(30),
                Clock.fixed(Instant.now().plus(Duration.ofMinutes(31)), ZoneOffset.UTC), TestCompanies.fixedContext(companyId));

        assertEquals(1, laterReaper.reapIdleWorkspaceContainers().closedTerminalCount());
        assertEquals(List.of("1001 Idle timeout"), closedTerminals);
    }
}
