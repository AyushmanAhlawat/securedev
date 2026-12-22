import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SecureDev terminal live-check client (JDK only, no extra tools). Run from backend/:
 *
 *   java api-tests/terminal-client/TerminalClient.java run    <sessionFile> <workspaceId> "<commands>"
 *   java api-tests/terminal-client/TerminalClient.java reuse  <sessionFile> <workspaceId>
 *   java api-tests/terminal-client/TerminalClient.java origin <sessionFile> <workspaceId> <origin>
 *   java api-tests/terminal-client/TerminalClient.java limit  <sessionFile> <workspaceId>
 *
 * The session file ("JSESSIONID=...") is only sent as the Cookie header; it and the ticket are never printed.
 */
public final class TerminalClient {

    private static final String BASE_URL = "http://localhost:8080";
    private static final String ALLOWED_ORIGIN = "http://localhost:5173";
    private static final Pattern TICKET_PATTERN = Pattern.compile("\"ticket\":\"([A-Za-z0-9_-]{43})\"");
    private static final Pattern ANSI_ESCAPE_PATTERN = Pattern.compile("\u001B\\[[0-9;?]*[A-Za-z]|\u001B\\][^\u0007]*\u0007|\r");

    private static final HttpClient HTTP_CLIENT = HttpClient.newHttpClient();

    public static void main(String[] arguments) throws Exception {
        if (arguments.length < 3) {
            System.err.println("usage: run|reuse|origin|limit <sessionFile> <workspaceId> [commands|origin]");
            System.exit(2);
        }
        String mode = arguments[0];
        String cookie = Files.readString(Path.of(arguments[1])).trim();
        String workspaceId = arguments[2];
        switch (mode) {
            case "run" -> runCommands(cookie, workspaceId, arguments[3]);
            case "reuse" -> reuseTicket(cookie, workspaceId);
            case "origin" -> foreignOrigin(cookie, workspaceId, arguments[3]);
            case "limit" -> fourthTerminal(cookie, workspaceId);
            default -> throw new IllegalArgumentException("unknown mode");
        }
    }

    /** POST .../terminal-sessions; prints only the status and expiresInSeconds. */
    private static String issueTicket(String cookie, String workspaceId) throws Exception {
        HttpResponse<String> response = HTTP_CLIENT.send(HttpRequest.newBuilder(
                        URI.create(BASE_URL + "/api/v1/workspaces/" + workspaceId + "/terminal-sessions"))
                .header("Cookie", cookie)
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        Matcher ticketMatcher = TICKET_PATTERN.matcher(response.body());
        if (response.statusCode() != 201 || !ticketMatcher.find()) {
            System.out.println("TICKET HTTP " + response.statusCode() + " " + response.body());
            System.exit(1);
        }
        System.out.println("TICKET HTTP 201, cache-control=" + response.headers().firstValue("Cache-Control").orElse("")
                + ", " + response.body().replaceAll("\"ticket\":\"[^\"]+\"", "\"ticket\":\"<hidden>\""));
        return ticketMatcher.group(1);
    }

    private static Terminal connect(String ticket, String origin) throws Exception {
        Terminal terminal = new Terminal();
        terminal.webSocket = HTTP_CLIENT.newWebSocketBuilder()
                .header("Origin", origin)
                .buildAsync(URI.create("ws://localhost:8080/api/v1/terminal/ws?ticket=" + ticket), terminal)
                .get(30, TimeUnit.SECONDS);
        return terminal;
    }

    private static String handshakeResult(String ticket, String origin) throws Exception {
        try {
            Terminal terminal = connect(ticket, origin);
            terminal.webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "done").get();
            terminal.closeCode.get(10, TimeUnit.SECONDS);
            return "CONNECTED (101)";
        } catch (ExecutionException handshakeFailure) {
            if (handshakeFailure.getCause() instanceof WebSocketHandshakeException refused) {
                return "REFUSED HTTP " + refused.getResponse().statusCode();
            }
            throw handshakeFailure;
        }
    }

    private static void runCommands(String cookie, String workspaceId, String commands) throws Exception {
        Terminal terminal = connect(issueTicket(cookie, workspaceId), ALLOWED_ORIGIN);
        terminal.webSocket.sendText("{\"type\":\"resize\",\"cols\":200,\"rows\":50}", true).get();
        terminal.webSocket.sendBinary(ByteBuffer.wrap((commands + "\nexit\n").getBytes(StandardCharsets.UTF_8)), true).get();
        int closeCode = terminal.closeCode.get(120, TimeUnit.SECONDS);
        System.out.println("----- terminal output -----");
        System.out.println(ANSI_ESCAPE_PATTERN.matcher(terminal.output()).replaceAll(""));
        System.out.println("----- closed " + closeCode + " " + terminal.closeReason + " -----");
    }

    private static void reuseTicket(String cookie, String workspaceId) throws Exception {
        String ticket = issueTicket(cookie, workspaceId);
        System.out.println("first use:  " + handshakeResult(ticket, ALLOWED_ORIGIN));
        System.out.println("second use: " + handshakeResult(ticket, ALLOWED_ORIGIN));
    }

    private static void foreignOrigin(String cookie, String workspaceId, String origin) throws Exception {
        String ticket = issueTicket(cookie, workspaceId);
        System.out.println("origin " + origin + ": " + handshakeResult(ticket, origin));
        System.out.println("same ticket, allowed origin: " + handshakeResult(ticket, ALLOWED_ORIGIN));
    }

    private static void fourthTerminal(String cookie, String workspaceId) throws Exception {
        List<Terminal> openTerminals = new ArrayList<>();
        for (int terminalNumber = 1; terminalNumber <= 4; terminalNumber++) {
            Terminal terminal = connect(issueTicket(cookie, workspaceId), ALLOWED_ORIGIN);
            openTerminals.add(terminal);
            Integer closeCode = terminal.closeCode.copy().completeOnTimeout(null, 3, TimeUnit.SECONDS).get();
            System.out.println("terminal " + terminalNumber + ": "
                    + (closeCode == null ? "open" : "closed " + closeCode + " " + terminal.closeReason));
        }
        for (Terminal openTerminal : openTerminals) {
            if (!openTerminal.closeCode.isDone()) {
                openTerminal.webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "done").get();
                // Wait for the server's close reply (as browsers do) instead of dropping the connection.
                System.out.println("closed by client, server replied " + openTerminal.closeCode.get(10, TimeUnit.SECONDS));
            }
        }
    }

    private static final class Terminal implements WebSocket.Listener {

        private final ByteArrayOutputStream receivedBytes = new ByteArrayOutputStream();
        private final CompletableFuture<Integer> closeCode = new CompletableFuture<>();
        private volatile String closeReason = "";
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
            closeReason = error.getClass().getSimpleName();
            closeCode.complete(-1);
        }

        String output() {
            synchronized (receivedBytes) {
                return receivedBytes.toString(StandardCharsets.UTF_8);
            }
        }
    }
}
