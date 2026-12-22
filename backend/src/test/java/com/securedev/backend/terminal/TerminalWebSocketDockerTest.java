package com.securedev.backend.terminal;

import com.securedev.backend.company.TestCompanies;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.DockerWorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerImage;
import com.securedev.backend.runtime.WorkspaceContainerRequest;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactoryImpl;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import com.securedev.backend.runtime.WorkspaceShellOutputListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.util.FileSystemUtils;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

/**
 * Feature I (I2-O1/O2) with a REAL container and bash: shell exit reaches the client as 1000, and a client
 * close is audited with the client's code. Skipped without Docker and securedev-base:1.
 */
@EnabledIf("com.securedev.backend.runtime.DockerTestSupport#dockerWithBaseImageAvailable")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TerminalWebSocketDockerTest {

    private static final Long USER_ACCOUNT_ID = 42L;
    private static final Long SHARED_PROJECT_ID = 9_901L;
    /** Audit rows only (no tenant rows are created here), so any company id will do. */
    private final Long companyId = 1L;

    @Autowired
    private com.securedev.backend.company.CompanyContext companyContext;

    @LocalServerPort
    private int serverPort;

    @Autowired
    private TerminalSessionTicketService terminalSessionTicketService;

    @Autowired
    private AuditService auditService;

    @MockitoBean
    private WorkspaceContainerService workspaceContainerService;

    private final HttpClient httpClient = HttpClient.newHttpClient();
    private Path testRootDirectory;
    private String workspaceId;
    private String containerId;
    private WorkspaceContainerRuntime workspaceContainerRuntime;

    @BeforeEach
    void startRealContainer() throws Exception {
        testRootDirectory = Files.createTempDirectory("securedev-terminal-docker-test").toRealPath();
        workspaceId = "ws-td" + UUID.randomUUID().toString().substring(0, 8);
        Files.createDirectories(testRootDirectory.resolve("workspaces").resolve(workspaceId));
        WorkspaceRuntimeProperties workspaceRuntimeProperties = new WorkspaceRuntimeProperties(
                DockerTestSupport.dockerHost(), DockerTestSupport.BASE_IMAGE, "securedev-base-tauri:1", 1.0,
                512L * 1024 * 1024, 64, Duration.ofMinutes(30), 3,
                testRootDirectory.resolve("workspaces").toString(), testRootDirectory.resolve("caches").toString(),
                testRootDirectory.resolve("toolchain-store").toString(), List.of());
        workspaceContainerRuntime = new DockerWorkspaceContainerRuntime(workspaceRuntimeProperties,
                DockerTestSupport.testRuntimeInstance());
        containerId = workspaceContainerRuntime.createContainer(new WorkspaceContainerSpecFactoryImpl(workspaceRuntimeProperties, TestCompanies.runtimeFolders(workspaceRuntimeProperties))
                .createWorkspaceContainerSpec(new WorkspaceContainerRequest(1L, workspaceId,
                        testRootDirectory.resolve("workspaces").resolve(workspaceId), WorkspaceContainerImage.BASE,
                        testRootDirectory.resolve("toolchain-store").resolve("linux-test"), List.of())));
        workspaceContainerRuntime.startContainer(containerId);
        RunningWorkspaceContainer runningWorkspaceContainer =
                new RunningWorkspaceContainer(workspaceId, containerId, SHARED_PROJECT_ID);
        when(workspaceContainerService.ensureWorkspaceContainerRunning(USER_ACCOUNT_ID, workspaceId))
                .thenReturn(runningWorkspaceContainer);
        when(workspaceContainerService.openWorkspaceShell(any(), anyInt(), anyInt(), any()))
                .thenAnswer(invocation -> workspaceContainerRuntime.openInteractiveShell(containerId,
                        invocation.<Integer>getArgument(1), invocation.<Integer>getArgument(2),
                        invocation.<WorkspaceShellOutputListener>getArgument(3)));
    }

    @AfterEach
    void removeRealContainer() throws Exception {
        workspaceContainerRuntime.removeContainer(containerId);
        FileSystemUtils.deleteRecursively(testRootDirectory);
    }

    private TerminalClient connect() throws Exception {
        String ticket = companyContext.callAs(companyId, () ->
                terminalSessionTicketService.issueTerminalSessionTicket(USER_ACCOUNT_ID, workspaceId)).ticket();
        TerminalClient terminalClient = new TerminalClient();
        terminalClient.webSocket = httpClient.newWebSocketBuilder()
                .header("Origin", "http://localhost:5173")
                .buildAsync(URI.create("ws://localhost:" + serverPort + "/api/v1/terminal/ws?ticket=" + ticket), terminalClient)
                .get(30, TimeUnit.SECONDS);
        return terminalClient;
    }

    @Test
    void realShellExitReachesTheClientAsNormalClose() throws Exception {
        TerminalClient terminalClient = connect();
        terminalClient.webSocket.sendBinary(ByteBuffer.wrap("echo marker-$((40+2))\nexit\n"
                .getBytes(StandardCharsets.UTF_8)), true).get();

        assertEquals(1000, terminalClient.closeCode.get(30, TimeUnit.SECONDS));
        assertEquals("Shell exited", terminalClient.closeReason);
        assertTrue(terminalClient.output().contains("marker-42"));
        assertTrue(awaitClosedAuditTarget().endsWith("close 1000"));
    }

    /** The live O2 sequence: 3 open, 4th refused, idle, then each closed by the client (which waits for the reply). */
    @Test
    void realShellClientClosesAfterIdleAreAuditedWithTheClientsCode() throws Exception {
        List<TerminalClient> openTerminals = new java.util.ArrayList<>();
        for (int terminalIndex = 0; terminalIndex < 3; terminalIndex++) {
            openTerminals.add(connect());
        }
        TerminalClient fourthTerminal = connect();
        assertEquals(1008, fourthTerminal.closeCode.get(10, TimeUnit.SECONDS));
        Thread.sleep(3_000);

        for (TerminalClient openTerminal : openTerminals) {
            openTerminal.webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "done").get();
            assertEquals(1000, openTerminal.closeCode.get(10, TimeUnit.SECONDS), "server replies to the client's close");
        }

        List<String> closedTargets = awaitClosedAuditTargets(3);
        closedTargets.forEach(closedTarget -> assertTrue(closedTarget.endsWith("close 1000"), closedTarget));
    }

    private String awaitClosedAuditTarget() throws InterruptedException {
        return awaitClosedAuditTargets(1).getFirst();
    }

    private List<String> awaitClosedAuditTargets(int expectedCount) throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            List<String> closedTargets = companyContext.callAs(companyId, () -> auditService.listProjectAuditEvents(SHARED_PROJECT_ID, 100)).stream()
                    .filter(auditEvent -> "TERMINAL_SESSION_CLOSED".equals(auditEvent.auditEventType()))
                    .map(auditEvent -> auditEvent.auditTargetDescription())
                    .filter(target -> target.startsWith(workspaceId))
                    .toList();
            if (closedTargets.size() >= expectedCount) {
                return closedTargets;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("no TERMINAL_SESSION_CLOSED");
    }

    private static final class TerminalClient implements WebSocket.Listener {

        private final ByteArrayOutputStream receivedBytes = new ByteArrayOutputStream();
        private final CompletableFuture<Integer> closeCode = new CompletableFuture<>();
        private volatile String closeReason;
        private WebSocket webSocket;

        @Override
        public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
            byte[] chunk = new byte[data.remaining()];
            data.get(chunk);
            synchronized (receivedBytes) {
                receivedBytes.writeBytes(chunk);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            closeReason = reason;
            closeCode.complete(statusCode);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            closeCode.complete(-1);
        }

        String output() {
            synchronized (receivedBytes) {
                return receivedBytes.toString(StandardCharsets.UTF_8);
            }
        }
    }
}
