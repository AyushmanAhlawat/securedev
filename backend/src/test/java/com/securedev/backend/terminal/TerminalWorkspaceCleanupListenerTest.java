package com.securedev.backend.terminal;

import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.project.SharedProjectDisabledEvent;
import com.securedev.backend.runtime.WorkspaceCacheStore;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import com.securedev.backend.workspace.WorkspaceDeletedEvent;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** Feature I (I.8): deleting a workspace or disabling a project closes its terminals and removes containers. */
class TerminalWorkspaceCleanupListenerTest {

    private final Long companyId = 1L;

    private final WorkspaceContainerService workspaceContainerService = mock(WorkspaceContainerService.class);
    private final TerminalSessionRegistry terminalSessionRegistry = new TerminalSessionRegistryImpl(
            new WorkspaceRuntimeProperties("unix:///var/run/docker.sock", "b", "t", 1.0, 1L, 1, Duration.ofMinutes(30), 3,
                    "workspaces", "caches", "toolchain-store", List.of()));
    private final WorkspaceCacheStore workspaceCacheStore = mock(WorkspaceCacheStore.class);
    private final com.securedev.backend.projectservices.WorkspaceServicesRunner workspaceServicesRunner =
            mock(com.securedev.backend.projectservices.WorkspaceServicesRunner.class);
    private final TerminalWorkspaceCleanupListener terminalWorkspaceCleanupListener =
            new TerminalWorkspaceCleanupListener(terminalSessionRegistry, workspaceContainerService, workspaceCacheStore,
                    workspaceServicesRunner, TestCompanies.fixedContext(companyId));
    private final List<String> closedTerminals = new ArrayList<>();

    private void openTerminal(String terminalSessionId, String workspaceId, Long sharedProjectId) {
        terminalSessionRegistry.tryOpenTerminalSession(terminalSessionId,
                new TerminalTicketGrant(companyId, 1L, workspaceId, sharedProjectId),
                (closeCode, safeReason) -> closedTerminals.add(terminalSessionId + " " + closeCode + " " + safeReason));
    }

    @Test
    void workspaceDeletionClosesOnlyThatWorkspacesTerminalsAndRemovesItsContainer() {
        openTerminal("a", "ws-del12345", 2L);
        openTerminal("b", "ws-keep1234", 2L);

        terminalWorkspaceCleanupListener.onWorkspaceDeleted(new WorkspaceDeletedEvent("ws-del12345", 2L));

        assertEquals(List.of("a 1008 Workspace deleted"), closedTerminals);
        verify(workspaceContainerService).removeWorkspaceContainer("ws-del12345", "removed (workspace deleted)");
        verify(workspaceCacheStore).deleteWorkspaceCache("ws-del12345");
        verify(workspaceServicesRunner).deleteWorkspaceServiceData("ws-del12345"); // I3: dev databases go too
    }

    @Test
    void cacheIsDeletedEvenWhenDockerFails() {
        org.mockito.Mockito.doThrow(new com.securedev.backend.runtime.WorkspaceContainerRuntimeException("Docker call failed: remove container"))
                .when(workspaceContainerService).removeWorkspaceContainer("ws-dock1234", "removed (workspace deleted)");

        terminalWorkspaceCleanupListener.onWorkspaceDeleted(new WorkspaceDeletedEvent("ws-dock1234", 2L));

        verify(workspaceCacheStore).deleteWorkspaceCache("ws-dock1234");
        verify(workspaceServicesRunner).deleteWorkspaceServiceData("ws-dock1234"); // even if Docker failed
    }

    @Test
    void projectDisableClosesAllItsTerminalsAndRemovesItsContainers() {
        openTerminal("a", "ws-p2aaaaaa", 2L);
        openTerminal("b", "ws-p2bbbbbb", 2L);
        openTerminal("c", "ws-p3cccccc", 3L);

        terminalWorkspaceCleanupListener.onSharedProjectDisabled(new SharedProjectDisabledEvent(companyId, 2L));

        assertEquals(2, closedTerminals.size());
        closedTerminals.forEach(closed -> assertEquals(true, closed.endsWith("1008 Project access removed")));
        verify(workspaceContainerService).removeProjectWorkspaceContainers(2L, "removed (project access removed)");
        org.mockito.Mockito.verifyNoInteractions(workspaceCacheStore); // disabled ≠ deleted: the workspace may come back
        org.mockito.Mockito.verifyNoInteractions(workspaceServicesRunner);
    }
}
