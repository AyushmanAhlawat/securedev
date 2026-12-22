package com.securedev.backend.terminal;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

@Component
public class WorkspaceContainerIdleReaperImpl implements WorkspaceContainerIdleReaper {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceContainerIdleReaperImpl.class);
    static final String IDLE_TERMINAL_REASON = "Idle timeout";
    static final String IDLE_CONTAINER_REASON = "stopped after idle timeout";

    private final WorkspaceContainerService workspaceContainerService;
    private final TerminalSessionRegistry terminalSessionRegistry;
    private final Duration containerIdleTimeout;
    private final Duration terminalIdleTimeout;
    private final Clock clock;
    private final CompanyContext companyContext;

    @Autowired
    public WorkspaceContainerIdleReaperImpl(WorkspaceContainerService workspaceContainerService,
                                            TerminalSessionRegistry terminalSessionRegistry,
                                            WorkspaceRuntimeProperties workspaceRuntimeProperties,
                                            TerminalProperties terminalProperties,
                                            CompanyContext companyContext) {
        this(workspaceContainerService, terminalSessionRegistry, workspaceRuntimeProperties.idleTimeout(),
                terminalProperties.sessionIdleTimeout(), Clock.systemUTC(), companyContext);
    }

    WorkspaceContainerIdleReaperImpl(WorkspaceContainerService workspaceContainerService,
                                     TerminalSessionRegistry terminalSessionRegistry, Duration containerIdleTimeout,
                                     Duration terminalIdleTimeout, Clock clock, CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.workspaceContainerService = workspaceContainerService;
        this.terminalSessionRegistry = terminalSessionRegistry;
        this.containerIdleTimeout = containerIdleTimeout;
        this.terminalIdleTimeout = terminalIdleTimeout;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    void reapEveryMinute() {
        try {
            IdleReapResult idleReapResult = reapIdleWorkspaceContainers();
            if (idleReapResult.closedTerminalCount() + idleReapResult.stoppedContainerCount()
                    + idleReapResult.removedOrphanCount() + idleReapResult.removedOrphanNetworkCount()
                    + idleReapResult.removedOutsideCount() > 0) {
                LOGGER.info("Idle reaper: {} terminal(s) closed, {} container(s) stopped, {} orphan(s) removed, "
                                + "{} orphan network(s) removed, {} removed outside SecureDev",
                        idleReapResult.closedTerminalCount(), idleReapResult.stoppedContainerCount(),
                        idleReapResult.removedOrphanCount(), idleReapResult.removedOrphanNetworkCount(),
                        idleReapResult.removedOutsideCount());
            }
        } catch (WorkspaceContainerRuntimeException dockerUnavailable) {
            LOGGER.warn("Idle reaper skipped: {}", dockerUnavailable.getMessage());
        }
    }

    @Override
    public IdleReapResult reapIdleWorkspaceContainers() {
        Instant now = clock.instant();
        int removedOutsideCount = workspaceContainerService.forgetContainersRemovedOutsideSecureDev();
        int closedTerminalCount = terminalSessionRegistry.closeTerminalSessionsIdleSince(
                now.minus(terminalIdleTimeout), CloseStatus.GOING_AWAY.getCode(), IDLE_TERMINAL_REASON);
        int stoppedContainerCount = 0;
        for (CompanyWorkspaceId idleWorkspace
                : workspaceContainerService.findRunningWorkspaceIdsIdleSince(now.minus(containerIdleTimeout))) {
            if (!terminalSessionRegistry.hasOpenTerminalSessions(idleWorkspace.workspaceId())) {
                companyContext.runAs(idleWorkspace.companyId(), () -> workspaceContainerService
                        .stopWorkspaceContainer(idleWorkspace.workspaceId(), IDLE_CONTAINER_REASON));
                stoppedContainerCount++;
            }
        }
        int removedOrphanCount = workspaceContainerService.removeOrphanedWorkspaceContainers();
        // After the containers: a network is only an orphan once its workspace (and container) are gone.
        int removedOrphanNetworkCount = workspaceContainerService.removeOrphanedWorkspaceNetworks();
        return new IdleReapResult(closedTerminalCount, stoppedContainerCount, removedOrphanCount,
                removedOrphanNetworkCount, removedOutsideCount);
    }
}
