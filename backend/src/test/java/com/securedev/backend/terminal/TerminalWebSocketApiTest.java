package com.securedev.backend.terminal;

import com.securedev.backend.company.TestTenants;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.runtime.FakeEchoShellSession;
import com.securedev.backend.runtime.WorkspaceShellOutputListener;
import com.securedev.backend.user.CurrentUserProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Feature I (I.7) over a real WebSocket: ticket, origin, single use, 3-terminal limit, frame cap, text frames,
 * byte-count-only auditing, and no ticket in the logs (security DEBUG logging on, as in the app).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "logging.level.org.springframework.security=DEBUG",
        "logging.level.org.springframework.security.web.FilterChainProxy=INFO"})
@ExtendWith(OutputCaptureExtension.class)
class TerminalWebSocketApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;
    @Autowired
    private com.securedev.backend.company.CompanyContext companyContext;

    private static final Long USER_ACCOUNT_ID = 41L;
    private static final Long SHARED_PROJECT_ID = 9_900L;
    private static final String ALLOWED_ORIGIN = "http://localhost:5173";

    @LocalServerPort
    private int serverPort;

    @Autowired
    private TerminalSessionTicketService terminalSessionTicketService;

    @Autowired
    private AuditService auditService;

    @MockitoBean
    private WorkspaceContainerService workspaceContainerService;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    /** Feature O3 (O3-G4): what the member may still do in their workspaces after a removal or a downgrade. */
    @MockitoBean
    private com.securedev.backend.workspace.WorkspaceService workspaceService;

    @Autowired
    private org.springframework.context.ApplicationEventPublisher applicationEventPublisher;

    @Autowired
    private org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final List<WebSocket> openedWebSockets = new ArrayList<>();
    private String workspaceId;

    @BeforeEach
    void setUp() {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        workspaceId = "ws-wt" + java.util.UUID.randomUUID().toString().substring(0, 8);
        when(currentUserProvider.getCurrentUserAccountId()).thenReturn(USER_ACCOUNT_ID);
        when(workspaceContainerService.ensureTerminalContainerRunning(USER_ACCOUNT_ID, workspaceId))
                .thenReturn(new RunningWorkspaceContainer(workspaceId, "container-1", SHARED_PROJECT_ID));
        when(workspaceContainerService.openWorkspaceShell(any(), anyInt(), anyInt(), any()))
                .thenAnswer(invocation -> new FakeEchoShellSession(invocation.<WorkspaceShellOutputListener>getArgument(3)));
    }

    @AfterEach
    void closeSockets() {
        openedWebSockets.forEach(WebSocket::abort);
    }

    private String issueTicket() {
        return companyContext.callAs(companyId, () ->
                terminalSessionTicketService.issueTerminalSessionTicket(USER_ACCOUNT_ID, workspaceId)).ticket();
    }

    private TerminalClient connect(String ticket, String origin) throws Exception {
        TerminalClient terminalClient = new TerminalClient();
        WebSocket webSocket = httpClient.newWebSocketBuilder()
                .header("Origin", origin)
                .buildAsync(URI.create("ws://localhost:" + serverPort + "/api/v1/terminal/ws?ticket=" + ticket), terminalClient)
                .get(10, TimeUnit.SECONDS);
        openedWebSockets.add(webSocket);
        terminalClient.webSocket = webSocket;
        return terminalClient;
    }

    private int handshakeStatus(String ticketQuery, String origin) {
        ExecutionException handshakeFailure = assertThrows(ExecutionException.class, () -> connect(ticketQuery, origin));
        return assertInstanceOf(WebSocketHandshakeException.class, handshakeFailure.getCause()).getResponse().statusCode();
    }

    @Test
    void ticketRouteGives201NoStoreTicket() throws Exception {
        // Like the frontend: the XSRF-TOKEN cookie, echoed in the X-XSRF-TOKEN header (CSRF is on for every write).
        HttpResponse<Void> tokenResponse = httpClient.send(HttpRequest.newBuilder(
                URI.create("http://localhost:" + serverPort + "/api/v1/auth/csrf")).build(),
                HttpResponse.BodyHandlers.discarding());
        String xsrfToken = tokenResponse.headers().allValues("Set-Cookie").stream()
                .filter(cookie -> cookie.startsWith("XSRF-TOKEN=")).findFirst().orElseThrow()
                .split(";")[0].substring("XSRF-TOKEN=".length());
        HttpResponse<String> response = httpClient.send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + serverPort + "/api/v1/workspaces/" + workspaceId + "/terminal-sessions"))
                .header("Cookie", "XSRF-TOKEN=" + xsrfToken).header("X-XSRF-TOKEN", xsrfToken)
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());

        assertEquals(201, response.statusCode());
        assertTrue(response.body().matches("\\{\"ticket\":\"[A-Za-z0-9_-]{43}\",\"expiresInSeconds\":30}"));
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElse(""));
    }

    @Test
    void bytesGoBothWaysResizeIsAcceptedAndOnlyByteCountsAreAudited(CapturedOutput capturedOutput) throws Exception {
        String ticket = issueTicket();
        TerminalClient terminalClient = connect(ticket, ALLOWED_ORIGIN);

        terminalClient.webSocket.sendText("{\"type\":\"resize\",\"cols\":120,\"rows\":40}", true).get();
        terminalClient.webSocket.sendBinary(ByteBuffer.wrap("echo secret-typed-text\n".getBytes(StandardCharsets.UTF_8)), true).get();
        assertTrue(terminalClient.awaitOutputContaining("secret-typed-text"));
        terminalClient.webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get();
        assertEquals(1000, terminalClient.awaitCloseCode());

        List<String> terminalAuditTargets = awaitAuditTargets("TERMINAL_SESSION_CLOSED");
        assertEquals(List.of(workspaceId), auditTargets("TERMINAL_SESSION_OPENED"));
        assertTrue(terminalAuditTargets.getFirst().matches(workspaceId + ": \\d+s, in 23 B, out 23 B, close 1000"),
                terminalAuditTargets.getFirst());
        assertFalse(capturedOutput.getAll().contains("secret-typed-text"), "terminal content never logged");
        assertFalse(capturedOutput.getAll().contains(ticket), "ticket never logged");
    }

    /** Input sent right after connecting (before the container and bash are up) is kept, in order, not lost. */
    @Test
    void inputSentBeforeTheShellIsReadyIsDeliveredOnceItIs() throws Exception {
        java.util.concurrent.atomic.AtomicReference<FakeEchoShellSession> slowShell = new java.util.concurrent.atomic.AtomicReference<>();
        when(workspaceContainerService.ensureTerminalContainerRunning(USER_ACCOUNT_ID, workspaceId)).thenAnswer(invocation -> {
            Thread.sleep(400); // a container being created
            return new RunningWorkspaceContainer(workspaceId, "container-1", SHARED_PROJECT_ID);
        });
        when(workspaceContainerService.openWorkspaceShell(any(), anyInt(), anyInt(), any())).thenAnswer(invocation -> {
            slowShell.set(FakeEchoShellSession.startingSlowly(invocation.<WorkspaceShellOutputListener>getArgument(3),
                    java.time.Duration.ofMillis(600)));
            return slowShell.get();
        });
        TerminalClient terminalClient = connect(issueTicket(), ALLOWED_ORIGIN);

        // At once, like the CLI test client: before the container and the shell exist.
        terminalClient.webSocket.sendBinary(ByteBuffer.wrap("early-1\n".getBytes(StandardCharsets.UTF_8)), true).get();
        terminalClient.webSocket.sendBinary(ByteBuffer.wrap("early-2\nexit\n".getBytes(StandardCharsets.UTF_8)), true).get();

        assertTrue(terminalClient.awaitOutputContaining("early-1\nearly-2\nexit\n"), "delivered, in order");
        assertEquals(1000, terminalClient.awaitCloseCode(), "and the exit at the end ran");
        assertTrue(slowShell.get().discardedInputs().isEmpty(), "nothing reached the shell before it was ready");
    }

    @Test
    void shellExitReachesTheClientAsNormalClose() throws Exception {
        TerminalClient terminalClient = connect(issueTicket(), ALLOWED_ORIGIN);
        terminalClient.webSocket.sendBinary(ByteBuffer.wrap("exit\n".getBytes(StandardCharsets.UTF_8)), true).get();

        assertEquals(1000, terminalClient.awaitCloseCode());
        assertEquals("Shell exited", terminalClient.closeReason);
        assertTrue(terminalClient.awaitOutputContaining("logout"));
        assertTrue(awaitAuditTargets("TERMINAL_SESSION_CLOSED").getFirst().endsWith("close 1000"));
    }

    @Test
    void clientCloseAfterIdleIsAuditedWithTheClientsCode() throws Exception {
        TerminalClient terminalClient = connect(issueTicket(), ALLOWED_ORIGIN);
        terminalClient.webSocket.sendBinary(ByteBuffer.wrap(new byte[]{'x'}), true).get();
        assertTrue(terminalClient.awaitOutputContaining("x"));
        Thread.sleep(3_000); // idle, like a terminal left open

        terminalClient.webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "done").get();
        assertEquals(1000, terminalClient.awaitCloseCode(), "server replies to the client's close");

        String closedTarget = awaitAuditTargets("TERMINAL_SESSION_CLOSED").getFirst();
        assertTrue(closedTarget.endsWith("close 1000"), closedTarget);
    }

    @Test
    void reusedUnknownMissingTicketsAndForeignOriginsAreRefused() throws Exception {
        String ticket = issueTicket();
        // Foreign origin first: refused BEFORE the ticket is redeemed, so the ticket still works afterwards.
        assertEquals(403, handshakeStatus(ticket, "http://evil.example"));
        connect(ticket, ALLOWED_ORIGIN);
        assertEquals(401, handshakeStatus(ticket, ALLOWED_ORIGIN), "single use");
        assertEquals(401, handshakeStatus("A".repeat(43), ALLOWED_ORIGIN));
        assertEquals(401, handshakeStatus("", ALLOWED_ORIGIN));
    }

    @Test
    void fourthTerminalOfAWorkspaceIsClosedWithPolicyViolation() throws Exception {
        for (int terminalIndex = 0; terminalIndex < 3; terminalIndex++) {
            TerminalClient openTerminal = connect(issueTicket(), ALLOWED_ORIGIN);
            openTerminal.webSocket.sendBinary(ByteBuffer.wrap(new byte[]{'x'}), true).get();
            assertTrue(openTerminal.awaitOutputContaining("x"));
        }

        TerminalClient fourthTerminal = connect(issueTicket(), ALLOWED_ORIGIN);

        assertEquals(1008, fourthTerminal.awaitCloseCode());
        assertEquals("Too many terminals for this workspace", fourthTerminal.closeReason);
    }

    @Test
    void framesOver64KbAndNonResizeTextAreRefused() throws Exception {
        TerminalClient bigFrameTerminal = connect(issueTicket(), ALLOWED_ORIGIN);
        bigFrameTerminal.webSocket.sendBinary(ByteBuffer.wrap(new byte[64 * 1024 + 1]), true);
        assertEquals(1009, bigFrameTerminal.awaitCloseCode());

        TerminalClient exactlyCapTerminal = connect(issueTicket(), ALLOWED_ORIGIN);
        exactlyCapTerminal.webSocket.sendBinary(ByteBuffer.wrap(new byte[64 * 1024]), true).get();
        assertTrue(exactlyCapTerminal.awaitOutputBytes(64 * 1024), "64 KB exactly is fine");
        exactlyCapTerminal.webSocket.sendText("{\"type\":\"exec\",\"cmd\":\"rm -rf /\"}", true);
        assertEquals(1003, exactlyCapTerminal.awaitCloseCode());
        assertEquals("Only resize messages are accepted as text", exactlyCapTerminal.closeReason);
    }

    @Test
    void accessLostAfterTheTicketClosesTheSocket() throws Exception {
        String ticket = issueTicket();
        when(workspaceContainerService.ensureTerminalContainerRunning(USER_ACCOUNT_ID, workspaceId))
                .thenThrow(new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.NOT_FOUND, "Workspace not found"));

        TerminalClient terminalClient = connect(ticket, ALLOWED_ORIGIN);

        assertEquals(1008, terminalClient.awaitCloseCode());
        assertEquals("Workspace not found", terminalClient.closeReason);
    }

    @Test
    void aRemovedMemberLosesTheOpenTerminalAtOnceAndAnUnusedTicketStopsWorking() throws Exception {
        TerminalClient openTerminal = openShell();
        String unusedTicket = issueTicket();
        accessBecomes(com.securedev.backend.workspace.WorkspaceAccessState.Access.NONE, true);

        assertEquals(1008, openTerminal.closeCode.get(1, TimeUnit.SECONDS), "closed within a second");
        assertEquals("Your access was removed", openTerminal.closeReason);
        assertEquals(401, handshakeStatus(unusedTicket, ALLOWED_ORIGIN), "the unused ticket was dropped");
        org.mockito.Mockito.verify(workspaceContainerService)
                .stopWorkspaceContainer(org.mockito.ArgumentMatchers.eq(workspaceId), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void aRemovalCommittedByTheMemberServiceClosesTheTerminalAfterTheCommit() throws Exception {
        TerminalClient openTerminal = openShell();
        when(workspaceService.listWorkspaceAccessOfUser(USER_ACCOUNT_ID)).thenReturn(List.of(
                new com.securedev.backend.workspace.WorkspaceAccessState(workspaceId, SHARED_PROJECT_ID,
                        com.securedev.backend.workspace.WorkspaceAccessState.Access.NONE)));
        // Published inside a transaction (like MemberServiceImpl.removeMember): the clean-up runs after the commit.
        transactionTemplate.executeWithoutResult(status -> {
            applicationEventPublisher.publishEvent(
                    new com.securedev.backend.member.MemberAccessChangedEvent(companyId, USER_ACCOUNT_ID, true));
            assertFalse(openTerminal.closeCode.isDone(), "nothing happens before the commit");
        });
        assertEquals(1008, openTerminal.closeCode.get(1, TimeUnit.SECONDS));
        assertEquals("Your access was removed", openTerminal.closeReason);
    }

    @Test
    void aDowngradeToReadOnlyClosesTheTerminalButKeepsTheContainerForReading() throws Exception {
        TerminalClient openTerminal = openShell();
        accessBecomes(com.securedev.backend.workspace.WorkspaceAccessState.Access.READ_ONLY, false);

        assertEquals(1008, openTerminal.closeCode.get(1, TimeUnit.SECONDS), "closed within a second");
        assertEquals("Your role no longer allows changing code", openTerminal.closeReason);
        org.mockito.Mockito.verify(workspaceContainerService, org.mockito.Mockito.never())
                .stopWorkspaceContainer(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void aMemberWhoKeepsWriteAccessKeepsTheTerminal() throws Exception {
        TerminalClient openTerminal = openShell();
        accessBecomes(com.securedev.backend.workspace.WorkspaceAccessState.Access.WRITE, false);
        openTerminal.webSocket.sendBinary(ByteBuffer.wrap("echo still-here\n".getBytes(StandardCharsets.UTF_8)), true).get();
        assertTrue(openTerminal.awaitOutputContaining("still-here"));
        assertFalse(openTerminal.closeCode.isDone());
    }

    /** A terminal whose shell is already running (its echo came back). */
    private TerminalClient openShell() throws Exception {
        TerminalClient terminalClient = connect(issueTicket(), ALLOWED_ORIGIN);
        terminalClient.webSocket.sendBinary(ByteBuffer.wrap("echo ready\n".getBytes(StandardCharsets.UTF_8)), true).get();
        assertTrue(terminalClient.awaitOutputContaining("ready"));
        return terminalClient;
    }

    /** What the member service publishes after a removal or role change (outside a transaction: runs at once). */
    private void accessBecomes(com.securedev.backend.workspace.WorkspaceAccessState.Access access, boolean removed) {
        when(workspaceService.listWorkspaceAccessOfUser(USER_ACCOUNT_ID)).thenReturn(List.of(
                new com.securedev.backend.workspace.WorkspaceAccessState(workspaceId, SHARED_PROJECT_ID, access)));
        applicationEventPublisher.publishEvent(
                new com.securedev.backend.member.MemberAccessChangedEvent(companyId, USER_ACCOUNT_ID, removed));
    }

    private List<String> awaitAuditTargets(String auditEventType) throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            List<String> targets = auditTargets(auditEventType);
            if (!targets.isEmpty()) {
                return targets;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("no " + auditEventType);
    }

    private List<String> auditTargets(String auditEventType) {
        return companyContext.callAs(companyId, () -> auditService.listProjectAuditEvents(SHARED_PROJECT_ID, 200)).stream()
                .filter(auditEvent -> auditEventType.equals(auditEvent.auditEventType()))
                .map(auditEvent -> auditEvent.auditTargetDescription())
                .filter(target -> target.startsWith(workspaceId))
                .toList();
    }

    /** Collects binary output and the close code. */
    private static final class TerminalClient implements WebSocket.Listener {

        private final java.io.ByteArrayOutputStream receivedBytes = new java.io.ByteArrayOutputStream();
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

        boolean awaitOutputContaining(String expectedText) throws InterruptedException {
            for (int attempt = 0; attempt < 100; attempt++) {
                synchronized (receivedBytes) {
                    if (receivedBytes.toString(StandardCharsets.UTF_8).contains(expectedText)) {
                        return true;
                    }
                }
                Thread.sleep(50);
            }
            return false;
        }

        boolean awaitOutputBytes(int expectedByteCount) throws InterruptedException {
            for (int attempt = 0; attempt < 100; attempt++) {
                synchronized (receivedBytes) {
                    if (receivedBytes.size() >= expectedByteCount) {
                        return true;
                    }
                }
                Thread.sleep(50);
            }
            return false;
        }

        int awaitCloseCode() throws Exception {
            return closeCode.get(10, TimeUnit.SECONDS);
        }
    }
}
