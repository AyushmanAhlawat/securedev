package com.securedev.backend.projectservices;

import com.securedev.backend.config.TooManyRequestsException;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectMemberRole;
import com.securedev.backend.projectservices.dto.WorkspaceSetupLogResponse;
import com.securedev.backend.terminal.RunningWorkspaceContainer;
import com.securedev.backend.terminal.WorkspaceContainerService;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Feature C2: the order of checks, the cooldown (60 s, 10 per hour) with Retry-After, and the container start. */
class WorkspaceSetupRerunServiceImplTest {

    private static final String WORKSPACE_ID = "ws-rerun001";
    private static final Long USER_ID = 7L;
    private static final Long PROJECT_ID = 2L;

    private final WorkspaceService workspaceService = mock(WorkspaceService.class);
    private final WorkspaceContainerService workspaceContainerService = mock(WorkspaceContainerService.class);
    private final WorkspaceSetupRunner workspaceSetupRunner = mock(WorkspaceSetupRunner.class);
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-22T09:00:00Z"));
    private WorkspaceSetupRerunServiceImpl rerunService;

    @BeforeEach
    void ownWorkspaceWithASetupToRun() {
        when(workspaceService.requireWorkspaceAccess(USER_ID, WORKSPACE_ID)).thenReturn(new WorkspaceAccessContext(
                WORKSPACE_ID, Path.of("/tmp/never-read"), new ProjectAccessGrant(PROJECT_ID, USER_ID, ProjectMemberRole.MEMBER, "frontend")));
        when(workspaceService.requireWorkspaceAccess(eq(8L), anyString()))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found"));
        when(workspaceContainerService.ensureWorkspaceContainerRunning(USER_ID, WORKSPACE_ID))
                .thenReturn(new RunningWorkspaceContainer(WORKSPACE_ID, "container-1", PROJECT_ID));
        when(workspaceSetupRunner.checkRerun(WORKSPACE_ID, PROJECT_ID)).thenReturn(SetupRerunOutcome.STARTED);
        when(workspaceSetupRunner.rerunSetup(WORKSPACE_ID, PROJECT_ID, "container-1", USER_ID)).thenReturn(SetupRerunOutcome.STARTED);
        when(workspaceSetupRunner.setupLog(WORKSPACE_ID)).thenReturn(new WorkspaceSetupLogResponse(WORKSPACE_ID, 2, "RUNNING",
                1, null, null, now.get(), null, 0L, "", false, 2, "USER_REQUEST"));
        rerunService = new WorkspaceSetupRerunServiceImpl(workspaceService, workspaceContainerService, workspaceSetupRunner,
                new Clock() {
                    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
                    @Override public Clock withZone(ZoneId zone) { return this; }
                    @Override public Instant instant() { return now.get(); }
                });
    }

    @Test
    void aRequestStartsTheContainerThenTheNextAttempt() {
        WorkspaceSetupLogResponse started = rerunService.requestRerun(USER_ID, WORKSPACE_ID);
        assertEquals("RUNNING", started.state());
        assertEquals(2, started.attemptNumber());
        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(workspaceContainerService, workspaceSetupRunner);
        inOrder.verify(workspaceContainerService).ensureWorkspaceContainerRunning(USER_ID, WORKSPACE_ID);
        inOrder.verify(workspaceSetupRunner).rerunSetup(WORKSPACE_ID, PROJECT_ID, "container-1", USER_ID);
    }

    @Test
    void oncePerMinuteWithRetryAfter() {
        rerunService.requestRerun(USER_ID, WORKSPACE_ID);
        now.set(now.get().plusSeconds(20));
        TooManyRequestsException tooSoon = assertThrows(TooManyRequestsException.class,
                () -> rerunService.requestRerun(USER_ID, WORKSPACE_ID));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, tooSoon.getStatusCode());
        assertEquals(40, tooSoon.retryAfterSeconds());
        assertEquals("40", tooSoon.getHeaders().getFirst("Retry-After"));
        verify(workspaceSetupRunner, times(1)).rerunSetup(anyString(), anyLong(), anyString(), anyLong());
        now.set(now.get().plusSeconds(40));
        rerunService.requestRerun(USER_ID, WORKSPACE_ID);
    }

    @Test
    void atMostTenPerHour() {
        for (int request = 0; request < 10; request++) {
            rerunService.requestRerun(USER_ID, WORKSPACE_ID);
            now.set(now.get().plusSeconds(61));
        }
        TooManyRequestsException hourly = assertThrows(TooManyRequestsException.class,
                () -> rerunService.requestRerun(USER_ID, WORKSPACE_ID));
        assertEquals(Duration.ofHours(1).minusSeconds(610).toSeconds(), hourly.retryAfterSeconds(), "until the oldest leaves the hour");
        now.set(now.get().plus(Duration.ofHours(1)));
        rerunService.requestRerun(USER_ID, WORKSPACE_ID);
    }

    @Test
    void refusalsComeBeforeTheCooldownAndNeverStartAnything() {
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> rerunService.requestRerun(8L, WORKSPACE_ID)).getStatusCode());
        when(workspaceSetupRunner.checkRerun(WORKSPACE_ID, PROJECT_ID)).thenReturn(SetupRerunOutcome.NO_SETUP);
        ResponseStatusException noSetup = assertThrows(ResponseStatusException.class, () -> rerunService.requestRerun(USER_ID, WORKSPACE_ID));
        assertEquals(HttpStatus.CONFLICT, noSetup.getStatusCode());
        assertEquals(WorkspaceSetupRerunServiceImpl.NO_SETUP_MESSAGE, noSetup.getReason());
        when(workspaceSetupRunner.checkRerun(WORKSPACE_ID, PROJECT_ID)).thenReturn(SetupRerunOutcome.ALREADY_RUNNING);
        ResponseStatusException running = assertThrows(ResponseStatusException.class, () -> rerunService.requestRerun(USER_ID, WORKSPACE_ID));
        assertEquals(HttpStatus.CONFLICT, running.getStatusCode());
        assertEquals(WorkspaceSetupRerunServiceImpl.ALREADY_RUNNING_MESSAGE, running.getReason());
        verify(workspaceContainerService, never()).ensureWorkspaceContainerRunning(any(), any());
        verify(workspaceSetupRunner, never()).rerunSetup(anyString(), anyLong(), anyString(), anyLong());

        // Refused requests do not count: the first accepted one is not "too soon".
        when(workspaceSetupRunner.checkRerun(WORKSPACE_ID, PROJECT_ID)).thenReturn(SetupRerunOutcome.STARTED);
        rerunService.requestRerun(USER_ID, WORKSPACE_ID);
    }
}
