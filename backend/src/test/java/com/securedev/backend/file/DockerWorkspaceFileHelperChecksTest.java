package com.securedev.backend.file;

import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectMemberRole;
import com.securedev.backend.runtime.ContainerFileHelperResult;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.terminal.PassThroughWorkTreeGuard;
import com.securedev.backend.terminal.RunningWorkspaceContainer;
import com.securedev.backend.terminal.TerminalSessionRegistry;
import com.securedev.backend.terminal.WorkspaceContainerService;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.socket.CloseStatus;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Feature C2: the checks around every helper run — kernel self-test once per server (503 + one ERROR if openat2 is
 * missing), an older image recreated with terminals told why, and a missing helper a fixed 503 (never a silent
 * recreate).
 */
class DockerWorkspaceFileHelperChecksTest {

    private static final WorkspaceAccessContext CONTEXT = new WorkspaceAccessContext("ws-checks1", Path.of("/unused"),
            new ProjectAccessGrant(1L, 7L, ProjectMemberRole.OWNER, null));
    private static final List<String> SELF_TEST = List.of("self-test");
    private static final ContainerFileHelperResult SELF_TEST_OK = result(0, "ok\0");
    private static final ContainerFileHelperResult CREATED = result(0, "1700000000000000000\0");

    private WorkspaceContainerService containerService;
    private WorkspaceContainerRuntime runtime;
    private TerminalSessionRegistry terminalSessionRegistry;
    private DockerWorkspaceFileHelper fileHelper;

    @BeforeEach
    void runningContainerOnTheCurrentImage() {
        containerService = mock(WorkspaceContainerService.class);
        when(containerService.findRunningWorkspaceContainer("ws-checks1"))
                .thenReturn(Optional.of(new RunningWorkspaceContainer("ws-checks1", "old-container", 1L)));
        when(containerService.ensureWorkspaceContainerRunning(7L, "ws-checks1"))
                .thenReturn(new RunningWorkspaceContainer("ws-checks1", "new-container", 1L));
        runtime = mock(WorkspaceContainerRuntime.class);
        when(runtime.runsCurrentImage(anyString())).thenReturn(true);
        terminalSessionRegistry = mock(TerminalSessionRegistry.class);
        fileHelper = new DockerWorkspaceFileHelper(containerService, runtime, new PassThroughWorkTreeGuard(),
                terminalSessionRegistry);
    }

    @Test
    void fileOperationsCountAsWorkspaceActivityAtMostEvery30Seconds() {
        when(runtime.runFileHelper(anyString(), eq(SELF_TEST), any(), any(), anyInt())).thenReturn(SELF_TEST_OK);
        when(runtime.runFileHelper(anyString(), eq(List.of("list", ".")), any(), any(), anyInt()))
                .thenReturn(result(0, "\0"));
        java.util.concurrent.atomic.AtomicReference<java.time.Instant> now =
                new java.util.concurrent.atomic.AtomicReference<>(java.time.Instant.parse("2026-12-23T10:00:00Z"));
        java.time.Clock clock = new java.time.Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public java.time.Instant instant() { return now.get(); }
        };
        fileHelper = new DockerWorkspaceFileHelper(containerService, runtime, new PassThroughWorkTreeGuard(),
                terminalSessionRegistry, clock);

        fileHelper.listFolder(CONTEXT, "");
        fileHelper.listFolder(CONTEXT, "");
        now.set(now.get().plusSeconds(29));
        fileHelper.listFolder(CONTEXT, "");
        verify(containerService, times(1)).recordWorkspaceContainerActivity("ws-checks1");

        now.set(now.get().plusSeconds(2));
        fileHelper.listFolder(CONTEXT, "");
        verify(containerService, times(2)).recordWorkspaceContainerActivity("ws-checks1");
    }

    @Test
    void theKernelIsCheckedOnceOnTheFirstRun() {
        when(runtime.runFileHelper(anyString(), eq(SELF_TEST), any(), any(), anyInt())).thenReturn(SELF_TEST_OK);
        when(runtime.runFileHelper(anyString(), eq(List.of("create-file", "a.txt", "0", "1")), any(), any(), anyInt()))
                .thenReturn(CREATED);

        fileHelper.createFile(CONTEXT, "a.txt", 0, new byte[]{'x'});
        fileHelper.createFile(CONTEXT, "a.txt", 0, new byte[]{'x'});

        verify(runtime, times(1)).runFileHelper(anyString(), eq(SELF_TEST), any(), any(), anyInt());
    }

    @Test
    void aKernelWithoutOpenat2Gives503AndNoMoreRuns() {
        when(runtime.runFileHelper(anyString(), eq(SELF_TEST), any(), any(), anyInt())).thenReturn(result(22, ""));

        for (int attempt = 0; attempt < 3; attempt++) {
            ResponseStatusException unavailable = assertThrows(ResponseStatusException.class, () -> answerOf(
                    () -> fileHelper.readFile(CONTEXT, "a.txt")));
            assertEquals(503, unavailable.getStatusCode().value());
            assertEquals("File operations are unavailable on this server (kernel too old)", unavailable.getReason());
        }
        verify(runtime, times(1)).runFileHelper(anyString(), any(), any(), any(), anyInt());
    }

    @Test
    void aMissingHelperIsAFixed503NeverASilentRecreate() {
        when(runtime.runFileHelper(anyString(), any(), any(), any(), anyInt())).thenReturn(result(127, ""));

        ResponseStatusException unavailable = assertThrows(ResponseStatusException.class, () -> answerOf(
                () -> fileHelper.readFile(CONTEXT, "a.txt")));

        assertEquals(503, unavailable.getStatusCode().value());
        assertEquals("File operations are unavailable for this workspace right now", unavailable.getReason());
        verify(containerService, never()).ensureWorkspaceContainerRunning(any(), anyString());
    }

    @Test
    void anOlderImageIsRecreatedAndOpenTerminalsAreToldWhy() {
        when(runtime.runsCurrentImage("old-container")).thenReturn(false);
        when(runtime.runFileHelper(eq("new-container"), eq(SELF_TEST), any(), any(), anyInt())).thenReturn(SELF_TEST_OK);
        when(runtime.runFileHelper(eq("new-container"), eq(List.of("create-file", "a.txt", "0", "1")), any(), any(),
                anyInt())).thenReturn(CREATED);

        fileHelper.createFile(CONTEXT, "a.txt", 0, new byte[]{'x'});

        verify(terminalSessionRegistry).closeWorkspaceTerminalSessions("ws-checks1",
                CloseStatus.SERVICE_RESTARTED.getCode(), "SecureDev was updated — reopen the terminal");
        verify(containerService).ensureWorkspaceContainerRunning(7L, "ws-checks1");
        verify(runtime, never()).runFileHelper(eq("old-container"), any(), any(), any(), anyInt());
    }

    private static Object answerOf(Runnable helperCall) {
        try {
            helperCall.run();
            return null;
        } catch (WorkspaceFileHelperException helperAnswer) {
            throw helperAnswer.toResponse("Could not read file");
        }
    }

    private static ContainerFileHelperResult result(int exitCode, String output) {
        return new ContainerFileHelperResult(exitCode, output.getBytes(StandardCharsets.UTF_8), false, false);
    }
}
