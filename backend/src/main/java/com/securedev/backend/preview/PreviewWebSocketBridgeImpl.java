package com.securedev.backend.preview;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.adapter.NativeWebSocketSession;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.server.support.DefaultHandshakeHandler;
import org.springframework.web.socket.server.support.WebSocketHttpRequestHandler;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Connects to the dev server FIRST (through the gateway, with the exact target), then completes the browser's
 * handshake with the subprotocol the dev server chose. Only the preview's own origin may open one. Messages up to
 * 1 MB; idle sockets close after {@code websocketIdleTimeout}; closing the preview closes them at once.
 */
@Component
public class PreviewWebSocketBridgeImpl implements PreviewWebSocketBridge {

    private static final Logger LOGGER = LoggerFactory.getLogger(PreviewWebSocketBridgeImpl.class);
    static final int MAX_MESSAGE_BYTES = 1_048_576;
    static final int MAX_SOCKETS_PER_PREVIEW = 20;
    private static final Duration UPSTREAM_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final int SEND_TIME_LIMIT_MILLIS = 10_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 4 * MAX_MESSAGE_BYTES;

    private final PreviewOrigins previewOrigins;
    private final PreviewService previewService;
    private final PreviewProperties previewProperties;
    private final HttpClient httpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(UPSTREAM_CONNECT_TIMEOUT).build();

    public PreviewWebSocketBridgeImpl(PreviewOrigins previewOrigins, PreviewService previewService,
                                      PreviewProperties previewProperties) {
        this.previewOrigins = previewOrigins;
        this.previewService = previewService;
        this.previewProperties = previewProperties;
    }

    @Override
    public void bridge(HttpServletRequest request, HttpServletResponse response, OpenPreview openPreview,
                       PreviewTarget previewTarget, PreviewGatewayEndpoint previewGatewayEndpoint) throws IOException {
        // Cross-site WebSocket hijacking: only pages of THIS preview may connect.
        if (!previewOrigins.originOf(openPreview.previewId()).equals(request.getHeader("Origin"))) {
            PreviewPages.blocked(response);
            return;
        }
        if (openPreview.connectionCount() >= MAX_SOCKETS_PER_PREVIEW) {
            PreviewPages.tooManyRequests(response);
            return;
        }
        List<String> requestedProtocols = requestedProtocols(request);
        BridgeHandler bridgeHandler = new BridgeHandler(openPreview);
        WebSocket.Builder upstreamBuilder = httpClient.newWebSocketBuilder()
                .connectTimeout(UPSTREAM_CONNECT_TIMEOUT)
                .header(PreviewGatewayImpl.KEY_HEADER, previewGatewayEndpoint.key())
                .header(PreviewGatewayImpl.TARGET_HEADER, previewTarget.hostAndPort())
                .header("Origin", "http://localhost:" + openPreview.port());
        String appCookies = PreviewForwarderImpl.withoutSecureDevCookies(request.getHeader("Cookie"));
        if (appCookies != null) {
            try {
                upstreamBuilder.header("Cookie", appCookies);
            } catch (IllegalArgumentException notForwardable) {
                // The app's cookies are simply not sent.
            }
        }
        if (!requestedProtocols.isEmpty()) {
            upstreamBuilder.subprotocols(requestedProtocols.getFirst(),
                    requestedProtocols.subList(1, requestedProtocols.size()).toArray(String[]::new));
        }
        WebSocket upstream;
        try {
            upstream = upstreamBuilder.buildAsync(URI.create("ws://127.0.0.1:" + previewGatewayEndpoint.hostPort()
                            + request.getRequestURI() + (request.getQueryString() == null ? "" : "?" + request.getQueryString())),
                    bridgeHandler.upstreamListener()).get(UPSTREAM_CONNECT_TIMEOUT.toSeconds() + 5, TimeUnit.SECONDS);
        } catch (ExecutionException handshakeFailure) {
            if (handshakeFailure.getCause() instanceof WebSocketHandshakeException refused
                    && refused.getResponse().headers().firstValue("X-SecureDev-Preview-Upstream").isPresent()) {
                PreviewPages.notAnswering(response);
            } else {
                PreviewPages.failed(response);
            }
            return;
        } catch (TimeoutException | IllegalArgumentException upstreamFailure) {
            PreviewPages.unavailable(response);
            return;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            PreviewPages.unavailable(response);
            return;
        }
        bridgeHandler.attachUpstream(upstream);
        String chosenProtocol = upstream.getSubprotocol() == null || upstream.getSubprotocol().isEmpty()
                ? null : upstream.getSubprotocol();
        WebSocketHttpRequestHandler handshake = new WebSocketHttpRequestHandler(bridgeHandler,
                new UpstreamProtocolHandshakeHandler(chosenProtocol));
        handshake.start();
        try {
            handshake.handleRequest(request, response);
        } catch (ServletException | RuntimeException handshakeFailure) {
            upstream.abort();
            PreviewPages.failed(response);
            return;
        }
        if (response.getStatus() != HttpServletResponse.SC_SWITCHING_PROTOCOLS) {
            upstream.abort(); // the browser's handshake was refused (bad version or key)
        }
    }

    private static List<String> requestedProtocols(HttpServletRequest request) {
        List<String> protocols = new ArrayList<>();
        for (String headerValue : Collections.list(request.getHeaders("Sec-WebSocket-Protocol"))) {
            for (String protocol : headerValue.split(",")) {
                if (!protocol.isBlank()) {
                    protocols.add(protocol.trim());
                }
            }
        }
        return protocols;
    }

    /** Answers the browser with the subprotocol the dev server chose (or none). */
    private static final class UpstreamProtocolHandshakeHandler extends DefaultHandshakeHandler {
        private final String chosenProtocol;

        UpstreamProtocolHandshakeHandler(String chosenProtocol) {
            this.chosenProtocol = chosenProtocol;
        }

        @Override
        protected String selectProtocol(List<String> requestedProtocols, WebSocketHandler webSocketHandler) {
            return chosenProtocol != null && requestedProtocols.contains(chosenProtocol) ? chosenProtocol : null;
        }
    }

    /** One bridged connection: the browser side (Spring) and the dev-server side (JDK client). */
    private final class BridgeHandler extends AbstractWebSocketHandler implements OpenPreview.PreviewConnection {

        private final OpenPreview openPreview;
        /** Messages from the dev server that arrive before the browser side is open. */
        private final Queue<WebSocketMessage<?>> pendingToBrowser = new ArrayDeque<>();
        private volatile WebSocket upstream;
        private WebSocketSession browserSession;
        private CompletableFuture<WebSocket> lastUpstreamSend;
        private volatile boolean finished;

        BridgeHandler(OpenPreview openPreview) {
            this.openPreview = openPreview;
        }

        void attachUpstream(WebSocket connectedUpstream) {
            this.upstream = connectedUpstream;
            this.lastUpstreamSend = CompletableFuture.completedFuture(connectedUpstream);
        }

        // ---------- browser side ----------

        @Override
        public void afterConnectionEstablished(WebSocketSession session) {
            session.setTextMessageSizeLimit(MAX_MESSAGE_BYTES);
            session.setBinaryMessageSizeLimit(MAX_MESSAGE_BYTES);
            jakarta.websocket.Session nativeSession = session instanceof NativeWebSocketSession nativeWebSocketSession
                    ? nativeWebSocketSession.getNativeSession(jakarta.websocket.Session.class) : null;
            if (nativeSession != null) {
                nativeSession.setMaxIdleTimeout(previewProperties.websocketIdleTimeout().toMillis());
                nativeSession.setMaxTextMessageBufferSize(MAX_MESSAGE_BYTES);
                nativeSession.setMaxBinaryMessageBufferSize(MAX_MESSAGE_BYTES);
            }
            synchronized (this) {
                browserSession = new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MILLIS,
                        SEND_BUFFER_LIMIT_BYTES);
                WebSocketMessage<?> pending;
                while ((pending = pendingToBrowser.poll()) != null) {
                    sendToBrowser(pending);
                }
            }
            openPreview.addConnection(this);
        }

        @Override
        protected void handleTextMessage(WebSocketSession session, TextMessage message) {
            String payload = message.getPayload();
            sendUpstream(webSocket -> webSocket.sendText(payload, true));
        }

        @Override
        protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
            ByteBuffer payload = ByteBuffer.allocate(message.getPayloadLength());
            payload.put(message.getPayload()).flip();
            sendUpstream(webSocket -> webSocket.sendBinary(payload, true));
        }

        @Override
        public void handleTransportError(WebSocketSession session, Throwable exception) {
            finish(CloseStatus.SERVER_ERROR);
        }

        @Override
        public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) {
            finish(closeStatus);
        }

        @Override
        public void closeForPreviewEnd() {
            finish(CloseStatus.GOING_AWAY.withReason("Preview closed"));
        }

        private synchronized void sendUpstream(java.util.function.Function<WebSocket, CompletableFuture<WebSocket>> send) {
            if (finished || lastUpstreamSend == null) {
                return;
            }
            // The JDK client allows one outstanding send: chain them.
            lastUpstreamSend = lastUpstreamSend.thenCompose(send).exceptionally(sendFailure -> {
                finish(CloseStatus.SERVER_ERROR);
                return upstream;
            });
        }

        // ---------- dev-server side ----------

        WebSocket.Listener upstreamListener() {
            return new WebSocket.Listener() {
                private final StringBuilder text = new StringBuilder();
                private final ByteArrayOutputStream binary = new ByteArrayOutputStream();

                @Override
                public void onOpen(WebSocket webSocket) {
                    webSocket.request(1);
                }

                @Override
                public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                    text.append(data);
                    if (text.length() > MAX_MESSAGE_BYTES) {
                        finish(CloseStatus.TOO_BIG_TO_PROCESS);
                        return null;
                    }
                    if (last) {
                        deliverToBrowser(new TextMessage(text.toString()));
                        text.setLength(0);
                    }
                    webSocket.request(1);
                    return null;
                }

                @Override
                public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
                    byte[] chunk = new byte[data.remaining()];
                    data.get(chunk);
                    binary.writeBytes(chunk);
                    if (binary.size() > MAX_MESSAGE_BYTES) {
                        finish(CloseStatus.TOO_BIG_TO_PROCESS);
                        return null;
                    }
                    if (last) {
                        deliverToBrowser(new BinaryMessage(binary.toByteArray()));
                        binary.reset();
                    }
                    webSocket.request(1);
                    return null;
                }

                @Override
                public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                    finish(sendableStatus(statusCode, reason));
                    return null;
                }

                @Override
                public void onError(WebSocket webSocket, Throwable error) {
                    finish(CloseStatus.SERVER_ERROR);
                }
            };
        }

        private synchronized void deliverToBrowser(WebSocketMessage<?> message) {
            if (finished) {
                return;
            }
            if (browserSession == null) {
                pendingToBrowser.add(message);
                return;
            }
            sendToBrowser(message);
        }

        private void sendToBrowser(WebSocketMessage<?> message) {
            try {
                browserSession.sendMessage(message);
                previewService.recordPreviewBytesServed(openPreview, message.getPayloadLength());
            } catch (IOException | RuntimeException sendFailure) {
                finish(CloseStatus.SERVER_ERROR);
            }
        }

        private void finish(CloseStatus closeStatus) {
            WebSocketSession sessionToClose;
            synchronized (this) {
                if (finished) {
                    return;
                }
                finished = true;
                sessionToClose = browserSession;
                pendingToBrowser.clear();
            }
            openPreview.removeConnection(this);
            WebSocket upstreamToClose = upstream;
            if (upstreamToClose != null) {
                upstreamToClose.sendClose(closeStatus.getCode() == CloseStatus.NO_STATUS_CODE.getCode()
                                ? WebSocket.NORMAL_CLOSURE : sendableStatus(closeStatus.getCode(), "").getCode(), "")
                        .orTimeout(5, TimeUnit.SECONDS)
                        .whenComplete((ignored, closeFailure) -> upstreamToClose.abort());
            }
            if (sessionToClose != null && sessionToClose.isOpen()) {
                try {
                    sessionToClose.close(closeStatus);
                } catch (IOException | RuntimeException closeFailure) {
                    LOGGER.debug("Preview WebSocket already closed");
                }
            }
        }
    }

    /** Codes that may not be SENT in a close frame (1005, 1006, 1015, out of range) become 1000 / 1011. */
    static CloseStatus sendableStatus(int statusCode, String reason) {
        if (statusCode == 1005 || statusCode == 1006) {
            return CloseStatus.NORMAL;
        }
        if (statusCode == 1015 || statusCode < 1000 || statusCode > 4999 || (statusCode >= 1016 && statusCode < 3000)) {
            return CloseStatus.SERVER_ERROR;
        }
        return new CloseStatus(statusCode, reason == null || reason.length() > 120 ? null : reason);
    }
}
