package com.securedev.backend.terminal;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.runtime.WorkspaceShellOutputListener;
import com.securedev.backend.runtime.WorkspaceShellSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * /api/v1/terminal/ws: binary frames are terminal bytes both ways; the only text frame accepted is
 * {"type":"resize","cols":..,"rows":..}. Frame contents are never logged or stored: only byte counts.
 */
@Component
public class WorkspaceTerminalWebSocketHandler extends AbstractWebSocketHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceTerminalWebSocketHandler.class);

    /** Set by {@link TerminalTicketHandshakeInterceptor} after the ticket was redeemed. */
    public static final String TICKET_GRANT_ATTRIBUTE = "securedev.terminalTicketGrant";
    static final String TOO_MANY_TERMINALS_REASON = "Too many terminals for this workspace";
    /** J1: the user's own cap across all their workspaces. */
    static final String TOO_MANY_USER_TERMINALS_REASON = "Too many terminals open in your workspaces";
    static final String ONLY_RESIZE_TEXT_REASON = "Only resize messages are accepted as text";
    static final String TOO_MUCH_EARLY_INPUT_REASON = "Too much input before the shell started";
    private static final int INITIAL_COLUMNS = 80;
    private static final int INITIAL_ROWS = 24;
    private static final int MAX_COLUMNS = 500;
    private static final int MAX_ROWS = 200;
    private static final int MAX_RESIZE_MESSAGE_CHARACTERS = 256;
    private static final int SEND_TIME_LIMIT_MILLISECONDS = 10_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 1024 * 1024;
    private static final int MAX_QUEUED_SENDS = 1024;

    private final WorkspaceContainerService workspaceContainerService;
    private final TerminalSessionRegistry terminalSessionRegistry;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final int maxFrameBytes;
    private final CompanyContext companyContext;
    private final Map<String, WorkspaceShellSession> shellSessionsByTerminalSessionId = new ConcurrentHashMap<>();
    private final Map<String, TerminalOutputSender> outputSendersByTerminalSessionId = new ConcurrentHashMap<>();
    /** Input typed before the shell is ready is held here (bounded), never dropped. */
    private final Map<String, TerminalInputGate> inputGatesByTerminalSessionId = new ConcurrentHashMap<>();

    public WorkspaceTerminalWebSocketHandler(WorkspaceContainerService workspaceContainerService,
                                             TerminalSessionRegistry terminalSessionRegistry,
                                             AuditService auditService,
                                             ObjectMapper objectMapper,
                                             TerminalProperties terminalProperties,
                                             CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.workspaceContainerService = workspaceContainerService;
        this.terminalSessionRegistry = terminalSessionRegistry;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.maxFrameBytes = terminalProperties.maxFrameBytes();
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession webSocketSession) {
        webSocketSession.setBinaryMessageSizeLimit(maxFrameBytes);
        webSocketSession.setTextMessageSizeLimit(maxFrameBytes);
        // Thread-safe sending (Docker's stream thread writes output) with a bounded buffer for slow browsers.
        WebSocketSession safeWebSocketSession = new ConcurrentWebSocketSessionDecorator(webSocketSession,
                SEND_TIME_LIMIT_MILLISECONDS, SEND_BUFFER_LIMIT_BYTES);
        TerminalTicketGrant terminalTicketGrant =
                (TerminalTicketGrant) webSocketSession.getAttributes().get(TICKET_GRANT_ATTRIBUTE);
        if (terminalTicketGrant == null) {
            closeQuietly(safeWebSocketSession, CloseStatus.POLICY_VIOLATION);
            return;
        }
        Optional<ActiveTerminalSession> activeTerminalSession = terminalSessionRegistry.tryOpenTerminalSession(
                webSocketSession.getId(), terminalTicketGrant,
                (closeCode, safeReason) -> closeQuietly(safeWebSocketSession, new CloseStatus(closeCode, safeReason)));
        if (activeTerminalSession.isEmpty()) {
            closeQuietly(safeWebSocketSession, CloseStatus.POLICY_VIOLATION.withReason(
                    terminalSessionRegistry.workspaceAtTerminalLimit(terminalTicketGrant.workspaceId())
                            ? TOO_MANY_TERMINALS_REASON : TOO_MANY_USER_TERMINALS_REASON));
            return;
        }
        // Registered before the (slow) container start: input arriving meanwhile is buffered, not lost.
        inputGatesByTerminalSessionId.put(webSocketSession.getId(), new TerminalInputGate(4 * maxFrameBytes));
        // A WebSocket thread has no session: the shell opens in the ticket's company.
        companyContext.runAs(terminalTicketGrant.companyId(),
                () -> openShell(webSocketSession.getId(), safeWebSocketSession, terminalTicketGrant));
    }

    /** Access is checked AGAIN here: a member removed (or a project disabled) after the ticket gets nothing. */
    private void openShell(String terminalSessionId, WebSocketSession safeWebSocketSession,
                           TerminalTicketGrant terminalTicketGrant) {
        try {
            RunningWorkspaceContainer runningWorkspaceContainer = workspaceContainerService.ensureTerminalContainerRunning(
                    terminalTicketGrant.userAccountId(), terminalTicketGrant.workspaceId());
            TerminalOutputSender terminalOutputSender = new TerminalOutputSender(terminalSessionId, safeWebSocketSession,
                    inputGatesByTerminalSessionId.get(terminalSessionId));
            outputSendersByTerminalSessionId.put(terminalSessionId, terminalOutputSender);
            WorkspaceShellSession workspaceShellSession = workspaceContainerService.openWorkspaceShell(
                    runningWorkspaceContainer, INITIAL_COLUMNS, INITIAL_ROWS, terminalOutputSender);
            shellSessionsByTerminalSessionId.put(terminalSessionId, workspaceShellSession);
            TerminalInputGate terminalInputGate = inputGatesByTerminalSessionId.get(terminalSessionId);
            if (terminalInputGate != null) {
                terminalInputGate.attachShell(workspaceShellSession);
            }
            auditService.recordAuditEvent(AuditEventType.TERMINAL_SESSION_OPENED, terminalTicketGrant.userAccountId(),
                    terminalTicketGrant.sharedProjectId(), terminalTicketGrant.workspaceId());
        } catch (ResponseStatusException refused) {
            // Not opened: forgotten without a CLOSED audit event. Reasons are fixed, safe texts.
            terminalSessionRegistry.forgetTerminalSession(terminalSessionId);
            TerminalInputGate unusedGate = inputGatesByTerminalSessionId.remove(terminalSessionId);
            if (unusedGate != null) {
                unusedGate.close();
            }
            TerminalOutputSender unusedSender = outputSendersByTerminalSessionId.remove(terminalSessionId);
            if (unusedSender != null) {
                unusedSender.shutdown();
            }
            CloseStatus closeStatus = refused.getStatusCode().is5xxServerError()
                    ? CloseStatus.SERVER_ERROR : CloseStatus.POLICY_VIOLATION;
            closeQuietly(safeWebSocketSession, closeStatus.withReason(refused.getReason()));
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession webSocketSession, BinaryMessage binaryMessage) {
        ByteBuffer payload = binaryMessage.getPayload();
        if (payload.remaining() > maxFrameBytes) {
            closeQuietly(webSocketSession, CloseStatus.TOO_BIG_TO_PROCESS);
            return;
        }
        TerminalInputGate terminalInputGate = inputGatesByTerminalSessionId.get(webSocketSession.getId());
        if (terminalInputGate == null) {
            return;
        }
        byte[] inputBytes = new byte[payload.remaining()];
        payload.get(inputBytes);
        if (!terminalInputGate.offerInput(inputBytes)) {
            closeQuietly(webSocketSession, CloseStatus.TOO_BIG_TO_PROCESS.withReason(TOO_MUCH_EARLY_INPUT_REASON));
            return;
        }
        terminalSessionRegistry.recordTerminalInput(webSocketSession.getId(), inputBytes.length);
    }

    @Override
    protected void handleTextMessage(WebSocketSession webSocketSession, TextMessage textMessage) {
        Optional<int[]> columnsAndRows = parseResize(textMessage.getPayload());
        if (columnsAndRows.isEmpty()) {
            closeQuietly(webSocketSession, CloseStatus.NOT_ACCEPTABLE.withReason(ONLY_RESIZE_TEXT_REASON));
            return;
        }
        WorkspaceShellSession workspaceShellSession = shellSessionsByTerminalSessionId.get(webSocketSession.getId());
        if (workspaceShellSession != null) {
            workspaceShellSession.resize(columnsAndRows.get()[0], columnsAndRows.get()[1]);
        }
    }

    /** Exactly {"type":"resize","cols":1..500,"rows":1..200}; anything else is refused. */
    private Optional<int[]> parseResize(String textPayload) {
        if (textPayload == null || textPayload.length() > MAX_RESIZE_MESSAGE_CHARACTERS) {
            return Optional.empty();
        }
        try {
            JsonNode resizeMessage = objectMapper.readTree(textPayload);
            if (resizeMessage == null || !resizeMessage.isObject() || resizeMessage.size() != 3
                    || !resizeMessage.path("type").isString() || !"resize".equals(resizeMessage.path("type").stringValue())
                    || !resizeMessage.path("cols").isInt() || !resizeMessage.path("rows").isInt()) {
                return Optional.empty();
            }
            int columns = resizeMessage.path("cols").intValue();
            int rows = resizeMessage.path("rows").intValue();
            if (columns < 1 || columns > MAX_COLUMNS || rows < 1 || rows > MAX_ROWS) {
                return Optional.empty();
            }
            return Optional.of(new int[]{columns, rows});
        } catch (JacksonException unreadable) {
            return Optional.empty();
        }
    }

    /** The connection broke (usually the client vanished): not a server failure, so never 1011. */
    @Override
    public void handleTransportError(WebSocketSession webSocketSession, Throwable transportError) {
        LOGGER.debug("Terminal transport error ({})", transportError.getClass().getSimpleName());
        closeQuietly(webSocketSession, CloseStatus.SESSION_NOT_RELIABLE);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession webSocketSession, CloseStatus closeStatus) {
        WorkspaceShellSession workspaceShellSession = shellSessionsByTerminalSessionId.remove(webSocketSession.getId());
        TerminalOutputSender terminalOutputSender = outputSendersByTerminalSessionId.remove(webSocketSession.getId());
        TerminalInputGate terminalInputGate = inputGatesByTerminalSessionId.remove(webSocketSession.getId());
        if (terminalInputGate != null) {
            terminalInputGate.close();
        }
        if (workspaceShellSession != null) {
            workspaceShellSession.close();
        }
        if (terminalOutputSender != null) {
            terminalOutputSender.shutdown();
        }
        terminalSessionRegistry.forgetTerminalSession(webSocketSession.getId()).ifPresent(closedSession -> {
            TerminalTicketGrant terminalTicketGrant = closedSession.terminalTicketGrant();
            companyContext.runAs(terminalTicketGrant.companyId(), () -> {
                if (workspaceShellSession != null) {
                    auditService.recordAuditEvent(AuditEventType.TERMINAL_SESSION_CLOSED,
                            terminalTicketGrant.userAccountId(), terminalTicketGrant.sharedProjectId(),
                            describeClosedSession(closedSession, closeStatus));
                }
                workspaceContainerService.recordWorkspaceContainerActivity(terminalTicketGrant.workspaceId());
            });
        });
    }

    /** "ws-…: 42s, in 120 B, out 3456 B, close 1000". No content, no reason text from the client. */
    private static String describeClosedSession(ActiveTerminalSession closedSession, CloseStatus closeStatus) {
        long durationSeconds = Duration.between(closedSession.openedAt(), Instant.now()).toSeconds();
        return closedSession.terminalTicketGrant().workspaceId() + ": " + durationSeconds + "s, in "
                + closedSession.bytesIn() + " B, out " + closedSession.bytesOut() + " B, close " + closeStatus.getCode();
    }

    @Override
    public boolean supportsPartialMessages() {
        return false;
    }

    private static void closeQuietly(WebSocketSession webSocketSession, CloseStatus closeStatus) {
        try {
            if (webSocketSession.isOpen()) {
                webSocketSession.close(closeStatus);
            }
        } catch (IOException | IllegalStateException alreadyClosing) {
            LOGGER.debug("Terminal close skipped ({})", alreadyClosing.getClass().getSimpleName());
        }
    }

    /**
     * Shell output → binary frames (split to the frame cap); a shell that exits closes the socket with 1000.
     * All socket writes run on this terminal's own sender thread, in order: Docker's stream thread may be
     * interrupted by docker-java, and an interrupted write would break the connection (seen as 1006/1011).
     */
    private final class TerminalOutputSender implements WorkspaceShellOutputListener {

        private final String terminalSessionId;
        private final WebSocketSession safeWebSocketSession;
        private final TerminalInputGate terminalInputGate;
        private final ThreadPoolExecutor sendExecutor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(MAX_QUEUED_SENDS), Thread.ofVirtual().name("terminal-send-", 0).factory());

        TerminalOutputSender(String terminalSessionId, WebSocketSession safeWebSocketSession,
                             TerminalInputGate terminalInputGate) {
            this.terminalSessionId = terminalSessionId;
            this.safeWebSocketSession = safeWebSocketSession;
            this.terminalInputGate = terminalInputGate;
        }

        @Override
        public void onShellOutput(byte[] outputBytes) {
            if (terminalInputGate != null) {
                terminalInputGate.onShellOutput(); // the prompt: the shell is about to read input
            }
            submit(() -> sendOutput(outputBytes));
            terminalSessionRegistry.recordTerminalOutput(terminalSessionId, outputBytes.length);
        }

        @Override
        public void onShellClosed() {
            submit(() -> closeQuietly(safeWebSocketSession, CloseStatus.NORMAL.withReason("Shell exited")));
        }

        private void sendOutput(byte[] outputBytes) {
            try {
                for (int offset = 0; offset < outputBytes.length; offset += maxFrameBytes) {
                    byte[] frameBytes = Arrays.copyOfRange(outputBytes, offset,
                            Math.min(outputBytes.length, offset + maxFrameBytes));
                    safeWebSocketSession.sendMessage(new BinaryMessage(frameBytes));
                }
            } catch (IOException | IllegalStateException sendFailure) {
                // Includes the decorator's "too slow / buffer full": the terminal is closed instead of piling up.
                closeQuietly(safeWebSocketSession, CloseStatus.SESSION_NOT_RELIABLE);
            }
        }

        /** A full queue means the browser cannot keep up: close (on a fresh thread, never Docker's). */
        private void submit(Runnable socketWork) {
            try {
                sendExecutor.execute(socketWork);
            } catch (RejectedExecutionException queueFullOrShutDown) {
                if (!sendExecutor.isShutdown()) {
                    Thread.ofVirtual().start(() -> closeQuietly(safeWebSocketSession, CloseStatus.SESSION_NOT_RELIABLE));
                }
            }
        }

        /** Lets already queued work (e.g. the final close frame) finish, then ends the thread. */
        void shutdown() {
            sendExecutor.shutdown();
        }
    }
}
