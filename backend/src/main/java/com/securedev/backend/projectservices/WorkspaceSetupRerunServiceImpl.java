package com.securedev.backend.projectservices;

import com.securedev.backend.disk.WorkspaceDiskLimits;
import com.securedev.backend.config.TooManyRequestsException;
import com.securedev.backend.projectservices.dto.WorkspaceSetupLogResponse;
import com.securedev.backend.terminal.RunningWorkspaceContainer;
import com.securedev.backend.terminal.WorkspaceContainerService;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Checks in this order: the caller's own workspace (404), something to run (409), not already running (409), the
 * cooldown (429: one request per 60 s, at most 10 per hour, per workspace), then the container and its services are
 * started like a terminal open, and the runner starts the next attempt.
 */
@Service
public class WorkspaceSetupRerunServiceImpl implements WorkspaceSetupRerunService {

    static final Duration MIN_INTERVAL = Duration.ofSeconds(60);
    static final Duration HOURLY_WINDOW = Duration.ofHours(1);
    static final int MAX_PER_HOUR = 10;
    static final String NO_SETUP_MESSAGE = "This project has no confirmed setup commands to run.";
    static final String ALREADY_RUNNING_MESSAGE = "The setup is already running in this workspace.";
    static final String COOLDOWN_MESSAGE = "The setup was started again recently. Please wait before trying again.";

    private final WorkspaceService workspaceService;
    private final WorkspaceContainerService workspaceContainerService;
    private final WorkspaceSetupRunner workspaceSetupRunner;
    private final Clock clock;
    /** J5.1: setup installs dependencies: refused over the disk limit. */
    private final WorkspaceDiskLimits workspaceDiskLimits;
    /** Accepted requests per workspace (in memory, per server instance, like the other limits). */
    private final Map<String, Deque<Instant>> acceptedRequestsByWorkspace = new ConcurrentHashMap<>();

    public WorkspaceSetupRerunServiceImpl(WorkspaceService workspaceService,
                                          WorkspaceContainerService workspaceContainerService,
                                          WorkspaceSetupRunner workspaceSetupRunner) {
        this(workspaceService, workspaceContainerService, workspaceSetupRunner, Clock.systemUTC(), WorkspaceDiskLimits.none());
    }

    @Autowired
    public WorkspaceSetupRerunServiceImpl(WorkspaceService workspaceService,
                                          WorkspaceContainerService workspaceContainerService,
                                          WorkspaceSetupRunner workspaceSetupRunner, WorkspaceDiskLimits workspaceDiskLimits) {
        this(workspaceService, workspaceContainerService, workspaceSetupRunner, Clock.systemUTC(), workspaceDiskLimits);
    }

    WorkspaceSetupRerunServiceImpl(WorkspaceService workspaceService, WorkspaceContainerService workspaceContainerService,
                                   WorkspaceSetupRunner workspaceSetupRunner, Clock clock) {
        this(workspaceService, workspaceContainerService, workspaceSetupRunner, clock, WorkspaceDiskLimits.none());
    }

    WorkspaceSetupRerunServiceImpl(WorkspaceService workspaceService, WorkspaceContainerService workspaceContainerService,
                                   WorkspaceSetupRunner workspaceSetupRunner, Clock clock, WorkspaceDiskLimits workspaceDiskLimits) {
        this.workspaceDiskLimits = workspaceDiskLimits;
        this.workspaceService = workspaceService;
        this.workspaceContainerService = workspaceContainerService;
        this.workspaceSetupRunner = workspaceSetupRunner;
        this.clock = clock;
    }

    @Override
    public WorkspaceSetupLogResponse requestRerun(Long actingUserAccountId, String workspaceId) {
        WorkspaceAccessContext workspaceAccessContext = workspaceService.requireWorkspaceAccess(actingUserAccountId, workspaceId);
        workspaceAccessContext.projectAccessGrant().requireCodeWrite(); // Feature O3
        workspaceDiskLimits.requireRoomToWrite(workspaceId);
        Long sharedProjectId = workspaceAccessContext.projectAccessGrant().sharedProjectId();
        requireStartable(workspaceSetupRunner.checkRerun(workspaceId, sharedProjectId));
        Instant now = clock.instant();
        Deque<Instant> acceptedRequests = acceptedRequestsByWorkspace.computeIfAbsent(workspaceId, ignored -> new ArrayDeque<>());
        synchronized (acceptedRequests) {
            requireOutsideCooldown(acceptedRequests, now);
            // Like a terminal open: the container and its services run (a stopped workspace is started).
            RunningWorkspaceContainer runningWorkspaceContainer =
                    workspaceContainerService.ensureWorkspaceContainerRunning(actingUserAccountId, workspaceId);
            SetupRerunOutcome outcome = workspaceSetupRunner.rerunSetup(workspaceId, sharedProjectId,
                    runningWorkspaceContainer.containerId(), actingUserAccountId);
            requireStartable(outcome);
            if (outcome == SetupRerunOutcome.QUEUE_FULL) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Too many setups are running right now. Please try again shortly.");
            }
            acceptedRequests.addLast(now);
        }
        return workspaceSetupRunner.setupLog(workspaceId);
    }

    private static void requireStartable(SetupRerunOutcome outcome) {
        if (outcome == SetupRerunOutcome.NO_SETUP) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, NO_SETUP_MESSAGE);
        }
        if (outcome == SetupRerunOutcome.ALREADY_RUNNING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ALREADY_RUNNING_MESSAGE);
        }
    }

    private static void requireOutsideCooldown(Deque<Instant> acceptedRequests, Instant now) {
        while (!acceptedRequests.isEmpty() && !acceptedRequests.peekFirst().isAfter(now.minus(HOURLY_WINDOW))) {
            acceptedRequests.removeFirst();
        }
        if (!acceptedRequests.isEmpty() && now.isBefore(acceptedRequests.peekLast().plus(MIN_INTERVAL))) {
            throw new TooManyRequestsException(COOLDOWN_MESSAGE,
                    Duration.between(now, acceptedRequests.peekLast().plus(MIN_INTERVAL)));
        }
        if (acceptedRequests.size() >= MAX_PER_HOUR) {
            throw new TooManyRequestsException(COOLDOWN_MESSAGE,
                    Duration.between(now, acceptedRequests.peekFirst().plus(HOURLY_WINDOW)));
        }
    }
}
