package com.securedev.backend.terminal;

import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** J1: a user's terminals are capped across all their workspaces, on top of each workspace's own cap. */
class UserLimitsTest {

    private static final WorkspaceRuntimeProperties RUNTIME = new WorkspaceRuntimeProperties("unix:///var/run/docker.sock",
            "securedev-base:1", "securedev-base-tauri:1", 1.0, 1L, 1, Duration.ofMinutes(30), 3, "w", "c", "t", List.of());

    @Test
    void terminalsAreCappedPerUserAcrossWorkspacesAndPerWorkspace() {
        TerminalSessionRegistryImpl registry = new TerminalSessionRegistryImpl(RUNTIME, new UserLimitsProperties(3, 4));
        TerminalSessionCloser noop = (code, reason) -> { };
        for (int index = 0; index < 3; index++) {
            assertTrue(registry.tryOpenTerminalSession("a" + index, grant(7L, "ws-a"), noop).isPresent());
        }
        assertFalse(registry.tryOpenTerminalSession("a3", grant(7L, "ws-a"), noop).isPresent(), "the workspace's own cap");
        assertTrue(registry.workspaceAtTerminalLimit("ws-a"));
        assertTrue(registry.tryOpenTerminalSession("b0", grant(7L, "ws-b"), noop).isPresent());
        assertFalse(registry.tryOpenTerminalSession("b1", grant(7L, "ws-b"), noop).isPresent(), "the user's cap (4)");
        assertFalse(registry.workspaceAtTerminalLimit("ws-b"), "so the reason names the user's cap");
        assertTrue(registry.tryOpenTerminalSession("c0", grant(8L, "ws-c"), noop).isPresent(), "another user");
        assertTrue(registry.tryOpenTerminalSession("d0", new TerminalTicketGrant(2L, 7L, "ws-d", 3L), noop).isPresent(),
                "the same id in another company is another user");
    }

    @Test
    void noUserCapWithoutLimits() {
        TerminalSessionRegistryImpl registry = new TerminalSessionRegistryImpl(RUNTIME);
        for (int index = 0; index < 9; index++) {
            assertTrue(registry.tryOpenTerminalSession("s" + index, grant(7L, "ws-" + index), (code, reason) -> { }).isPresent());
        }
    }

    private static TerminalTicketGrant grant(Long userAccountId, String workspaceId) {
        return new TerminalTicketGrant(1L, userAccountId, workspaceId, 3L);
    }
}
