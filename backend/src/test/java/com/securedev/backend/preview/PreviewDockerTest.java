package com.securedev.backend.preview;

import org.junit.jupiter.api.BeforeEach;
import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.packages.PackageNetworkNames;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.runtime.ContainerCommandResult;
import com.securedev.backend.runtime.DockerTestSupport;
import com.securedev.backend.runtime.WorkspaceCacheStore;
import com.securedev.backend.runtime.WorkspaceContainerImage;
import com.securedev.backend.runtime.WorkspaceContainerLabels;
import com.securedev.backend.runtime.WorkspaceContainerRequest;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactory;
import com.securedev.backend.runtime.WorkspaceContainerSummary;
import com.securedev.backend.terminal.RunningWorkspaceContainer;
import com.securedev.backend.terminal.WorkspaceContainerEndedEvent;
import com.securedev.backend.terminal.WorkspaceContainerService;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.workspace.Workspace;
import com.securedev.backend.workspace.WorkspaceRepository;
import com.securedev.backend.workspace.WorkspaceStatus;
import com.github.dockerjava.api.DockerClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockReset;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.util.FileSystemUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * (One Docker setup for ordered steps: the mocks are stubbed once and never reset between them.)
 * <p>
 * Feature I4 Part 2 against REAL Docker, end to end: browser-style raw sockets → the preview listener → the real
 * preview gateway (127.0.0.1 only) → a Python dev server (HTTP + WebSocket) in a hardened workspace container.
 * Own instance label, gateway role, edge network and workspace networks; the live app's objects are never touched.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "securedev.preview.gateway-enabled=true",
        "securedev.preview.high-volume-bytes=100000"})
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@EnabledIf("com.securedev.backend.preview.PreviewDockerTest#dockerWithImagesAvailable")
class PreviewDockerTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;
    @Autowired
    private com.securedev.backend.company.CompanyFolders companyFolders;
    @Autowired
    private com.securedev.backend.company.CompanyContext companyContext;

    /** The ordered steps share one company (created in the @BeforeAll below); mocks are reset after each test. */
    @BeforeEach
    void inTheClassCompany() {
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
    }

    private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 6);
    private static final Path TEST_ROOT = createTestRoot();
    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(999_500L);
    /** stdlib only: HTTP (/, /headers, /big) and a WebSocket echo that answers with the first offered subprotocol. */
    private static final String DEV_SERVER = """
            import sys, json, base64, hashlib
            from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
            GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
            class Handler(BaseHTTPRequestHandler):
                protocol_version = "HTTP/1.1"
                def log_message(self, *args):
                    pass
                def do_GET(self):
                    if self.headers.get("Upgrade", "").lower() == "websocket":
                        return self.websocket()
                    if self.path == "/headers":
                        body = json.dumps({k.lower(): v for k, v in self.headers.items()}).encode()
                        self.send_response(200)
                        self.send_header("Content-Type", "application/json")
                    elif self.path == "/big":
                        body = b"x" * 200000
                        self.send_response(200)
                        self.send_header("Content-Type", "text/plain")
                    else:
                        body = ("hello from dev server on " + sys.argv[1]).encode()
                        self.send_response(200)
                        self.send_header("Content-Type", "text/html")
                        self.send_header("Set-Cookie", "app=1; Path=/")
                        self.send_header("Set-Cookie", "wide=1; Domain=preview.localhost; Path=/")
                        self.send_header("Cache-Control", "max-age=3600")
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)
                def websocket(self):
                    accept = base64.b64encode(hashlib.sha1((self.headers["Sec-WebSocket-Key"] + GUID).encode()).digest()).decode()
                    self.send_response(101)
                    self.send_header("Upgrade", "websocket")
                    self.send_header("Connection", "Upgrade")
                    self.send_header("Sec-WebSocket-Accept", accept)
                    protocol = self.headers.get("Sec-WebSocket-Protocol")
                    if protocol:
                        self.send_header("Sec-WebSocket-Protocol", protocol.split(",")[0].strip())
                    self.end_headers()
                    self.wfile.flush()
                    sock = self.connection
                    def read(n):
                        data = b""
                        while len(data) < n:
                            chunk = sock.recv(n - len(data))
                            if not chunk:
                                raise EOFError
                            data += chunk
                        return data
                    try:
                        while True:
                            head = read(2)
                            opcode, length = head[0] & 15, head[1] & 127
                            if length == 126:
                                length = int.from_bytes(read(2), "big")
                            mask = read(4)
                            payload = bytes(b ^ mask[i % 4] for i, b in enumerate(read(length)))
                            if opcode == 8:
                                sock.sendall(b"\\x88\\x02\\x03\\xe8")
                                return
                            if opcode == 1:
                                out = b"echo:" + payload
                                sock.sendall(bytes([0x81, len(out)]) + out)
                    except EOFError:
                        return
            ThreadingHTTPServer((sys.argv[2], int(sys.argv[1])), Handler).serve_forever()
            """;

    @DynamicPropertySource
    static void ownFolders(DynamicPropertyRegistry dynamicPropertyRegistry) {
        dynamicPropertyRegistry.add("securedev.git.workspace-root-directory", () -> TEST_ROOT.resolve("workspaces").toString());
        dynamicPropertyRegistry.add("securedev.runtime.workspace-root-directory", () -> TEST_ROOT.resolve("workspaces").toString());
        dynamicPropertyRegistry.add("securedev.toolchain.store-root-directory", () -> TEST_ROOT.resolve("toolchain-store").toString());
        dynamicPropertyRegistry.add("securedev.runtime.toolchain-store-root-directory", () -> TEST_ROOT.resolve("toolchain-store").toString());
        dynamicPropertyRegistry.add("securedev.runtime.workspace-cache-root-directory", () -> TEST_ROOT.resolve("caches").toString());
        dynamicPropertyRegistry.add("securedev.storage.data-root-directory", () -> TEST_ROOT.resolve("data").toString());
        dynamicPropertyRegistry.add("securedev.preview.gateway-role", () -> "itest-preview-" + RUN_ID);
        dynamicPropertyRegistry.add("securedev.preview.gateway-edge-network", () -> "securedev-itest-pedge-" + RUN_ID);
        dynamicPropertyRegistry.add("securedev.preview.gateway-storage-root-directory", () -> TEST_ROOT.resolve("preview-gateway").toString());
    }

    static boolean dockerWithImagesAvailable() {
        try (DockerClient availabilityClient = DockerTestSupport.createDockerClient()) {
            for (String imageName : List.of("securedev-base:1", "securedev-preview-gateway:1", "securedev-package-gateway:1")) {
                availabilityClient.inspectImageCmd(imageName).exec();
            }
            return true;
        } catch (Exception dockerOrImageUnavailable) {
            return false;
        }
    }

    @Autowired private PreviewListener previewListener;
    @Autowired private PreviewGateway previewGateway;
    @Autowired private WorkspaceContainerRuntime workspaceContainerRuntime;
    @Autowired private WorkspaceContainerSpecFactory workspaceContainerSpecFactory;
    @Autowired private WorkspaceCacheStore workspaceCacheStore;
    @Autowired private UserAccountService userAccountService;
    @Autowired private SharedProjectRepository sharedProjectRepository;
    @Autowired private WorkspaceRepository workspaceRepository;
    @Autowired private ApplicationEventPublisher applicationEventPublisher;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private org.springframework.test.web.servlet.MockMvc mockMvc;

    @MockitoBean(reset = MockReset.NONE) private CurrentUserProvider currentUserProvider;
    @MockitoBean(reset = MockReset.NONE) private GithubAppClient githubAppClient;
    @MockitoBean(reset = MockReset.NONE) private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;
    @MockitoBean(reset = MockReset.NONE) private WorkspaceContainerService workspaceContainerService;

    private UserAccount ownerUserAccount;
    private UserAccount memberUserAccount;
    private UserAccount otherMemberUserAccount;
    private Long sharedProjectId;
    private final String workspaceA = "ws-pva" + RUN_ID;
    private final String workspaceB = "ws-pvb" + RUN_ID;
    private final AtomicReference<String> containerA = new AtomicReference<>();
    private String containerB;
    private final List<String> createdContainers = new ArrayList<>();
    // Shared between the ordered steps
    private String previewIdA;
    private String cookieA;
    private String cookieB;
    private String previewIdB;

    /** Everything this test mounts lives here, created at class load (long before any Docker call). */
    private static Path createTestRoot() {
        try {
            Path testRoot = Files.createTempDirectory("securedev-itest-preview-").toRealPath();
            Files.createDirectories(testRoot.resolve("toolchain-store/linux"));
            Files.createDirectories(testRoot.resolve("caches"));
            Files.createDirectories(testRoot.resolve("workspaces"));
            return testRoot;
        } catch (IOException ioFailure) {
            throw new IllegalStateException(ioFailure);
        }
    }

    @BeforeAll
    void projectTwoMembersAndTwoWorkspaceContainers() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        ownerUserAccount = registerOwner("pd-owner-" + RUN_ID);
        memberUserAccount = registerUser("pd-member-" + RUN_ID);
        otherMemberUserAccount = registerUser("pd-other-" + RUN_ID);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString())).thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");

        signInAs(ownerUserAccount);
        String projectJson = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"pd-org\",\"githubRepoName\":\"pd-repo-" + RUN_ID + "\"}"))
                .andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        for (UserAccount member : new UserAccount[] {memberUserAccount, otherMemberUserAccount}) {
            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .post("/api/v1/projects/{id}/members", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"githubLogin\":\"" + member.getGithubLogin() + "\",\"sharedFolderPath\":\"frontend\"}"));
        }
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put("/api/v1/projects/{id}/preview-settings", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"previewEnabled\":true}"));

        for (String workspaceId : List.of(workspaceA, workspaceB)) {
            Path workTree = Files.createDirectories(TEST_ROOT.resolve("workspaces").resolve(workspaceId));
            Files.writeString(workTree.resolve("devserver.py"), DEV_SERVER);
            Workspace workspace = new Workspace(workspaceId, sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(),
                    workspaceId.equals(workspaceA) ? memberUserAccount : otherMemberUserAccount, workTree.toString());
            workspace.setStatus(WorkspaceStatus.READY);
            workspaceRepository.save(workspace);
            workspaceContainerRuntime.createNetwork(PackageNetworkNames.workspaceNetworkOf(workspaceId), true,
                    Map.of(WorkspaceContainerLabels.ROLE, PackageNetworkNames.WORKSPACE_NETWORK_ROLE));
        }
        containerA.set(startWorkspaceContainer(workspaceA));
        startDevServer(containerA.get(), 5173, "0.0.0.0");
        startDevServer(containerA.get(), 5174, "127.0.0.1");
        containerB = startWorkspaceContainer(workspaceB);
        startDevServer(containerB, 8000, "0.0.0.0");
        when(workspaceContainerService.ensureWorkspaceContainerRunning(any(), eq(workspaceA)))
                .thenAnswer(invocation -> new RunningWorkspaceContainer(workspaceA, containerA.get(), sharedProjectId));
        when(workspaceContainerService.findRunningWorkspaceContainer(workspaceA))
                .thenAnswer(invocation -> Optional.of(new RunningWorkspaceContainer(workspaceA, containerA.get(), sharedProjectId)));
        when(workspaceContainerService.ensureWorkspaceContainerRunning(any(), eq(workspaceB)))
                .thenReturn(new RunningWorkspaceContainer(workspaceB, containerB, sharedProjectId));
    }

    @AfterAll
    void removeEverything() {
        dumpGatewayErrors();
        for (String containerId : createdContainers) {
            try {
                workspaceContainerRuntime.removeContainer(containerId);
            } catch (RuntimeException alreadyGone) {
                // removed by a step
            }
        }
        for (String role : List.of("itest-preview-" + RUN_ID, "itest-occ-" + RUN_ID)) {
            for (WorkspaceContainerSummary infrastructure : workspaceContainerRuntime.findInfrastructureContainers(role)) {
                workspaceContainerRuntime.removeContainer(infrastructure.containerId());
            }
        }
        for (String networkName : List.of(PackageNetworkNames.workspaceNetworkOf(workspaceA),
                PackageNetworkNames.workspaceNetworkOf(workspaceB), "securedev-itest-pedge-" + RUN_ID)) {
            workspaceContainerRuntime.removeNetwork(networkName);
        }
        FileSystemUtils.deleteRecursively(TEST_ROOT.toFile());
    }

    /** Diagnostics on failure: the gateway's fatal nginx errors only (keys masked). */
    private void dumpGatewayErrors() {
        try (DockerClient dockerClient = DockerTestSupport.createDockerClient()) {
            for (WorkspaceContainerSummary gateway : workspaceContainerRuntime.findInfrastructureContainers("itest-preview-" + RUN_ID)) {
                StringBuilder logs = new StringBuilder();
                dockerClient.logContainerCmd(gateway.containerId()).withStdErr(true).withStdOut(true)
                        .exec(new com.github.dockerjava.api.async.ResultCallback.Adapter<com.github.dockerjava.api.model.Frame>() {
                            @Override
                            public void onNext(com.github.dockerjava.api.model.Frame frame) {
                                logs.append(new String(frame.getPayload(), StandardCharsets.UTF_8));
                            }
                        }).awaitCompletion(10, java.util.concurrent.TimeUnit.SECONDS);
                for (String line : logs.toString().split("\n")) {
                    if (line.matches(".*\\[(emerg|alert|crit)\\].*")) {
                        System.out.println("GATEWAY-LOG " + line.replaceAll("[A-Za-z0-9_-]{43}", "<key>"));
                    }
                }
            }
        } catch (Exception diagnosticsFailure) {
            System.out.println("GATEWAY-LOG unavailable: " + diagnosticsFailure.getClass().getSimpleName());
        }
    }

    // ---------- the steps ----------

    @Test
    @Order(1)
    void theMembersDevServerAnswersThroughThePreviewWithTheOriginsHeaders() throws Exception {
        signInAs(memberUserAccount);
        Opened opened = openPreview(workspaceA, 5173);
        previewIdA = opened.previewId();
        cookieA = exchange(opened);
        String host = hostOf(previewIdA);

        RawResponse page = send("GET", "/", host, cookieA + "; JSESSIONID=0123456789ABCDEF; theme=dark",
                Map.of("Sec-Fetch-Site", "none", "Sec-Fetch-Mode", "navigate"));
        assertEquals(200, page.status());
        assertTrue(page.body().contains("hello from dev server on 5173"), page.body());
        assertEquals("no-store", page.header("cache-control"), "the app's max-age is replaced");
        assertEquals("no-referrer", page.header("referrer-policy"));
        assertEquals("noindex, nofollow", page.header("x-robots-tag"));
        assertEquals("frame-ancestors 'none'", page.header("content-security-policy"));
        assertEquals(List.of("app=1; Path=/"), page.headers("set-cookie"), "Domain=preview.localhost is dropped");

        RawResponse headers = send("GET", "/headers", host, cookieA + "; JSESSIONID=0123456789ABCDEF; theme=dark",
                Map.of("Sec-Fetch-Site", "same-origin", "Sec-Fetch-Mode", "cors", "Origin", originOf(previewIdA),
                        "Authorization", "Bearer should-never-arrive", "X-Forwarded-For", "6.6.6.6",
                        "X-SecureDev-Preview-Target", "10.0.0.1:22"));
        String seen = headers.body().toLowerCase(Locale.ROOT);
        assertTrue(seen.contains("\"host\": \"localhost:5173\""), seen);
        assertTrue(seen.contains("\"origin\": \"http://localhost:5173\""), seen);
        assertTrue(seen.contains("\"cookie\": \"theme=dark\""), "only the app's own cookie: " + seen);
        for (String neverForwarded : List.of("securedev_preview", "jsessionid", "authorization", "should-never-arrive",
                "x-forwarded-for", "6.6.6.6", "x-securedev", "10.0.0.1")) {
            assertFalse(seen.contains(neverForwarded), neverForwarded + " reached the app: " + seen);
        }
    }

    @Test
    @Order(2)
    void hmrStyleWebSocketsWorkFromThePreviewOnly() throws Exception {
        String host = hostOf(previewIdA);
        WebSocketResult webSocket = webSocketEcho(host, cookieA, originOf(previewIdA), "vite-hmr", "ping");
        assertEquals(101, webSocket.status());
        assertEquals("vite-hmr", webSocket.protocol(), "the dev server's subprotocol is passed on");
        assertEquals("echo:ping", webSocket.echo());

        assertEquals(403, webSocketEcho(host, cookieA, "http://evil.example", "vite-hmr", "ping").status(),
                "cross-site WebSocket hijacking refused");
        assertEquals(403, webSocketEcho(host, cookieA, originOf("zzzzzzzzzzzzzzzzzzzz"), null, "ping").status(),
                "another preview's page (same-site) refused");
    }

    @Test
    @Order(3)
    void blockedPathsCrossSiteRequestsAndForeignCookiesAreRefused() throws Exception {
        String host = hostOf(previewIdA);
        for (String blockedPath : List.of("/.env", "/@fs/etc/passwd", "/%2egit/config", "/.securedev/services.yaml",
                "/node_modules/.cache/x")) {
            assertEquals(403, send("GET", blockedPath, host, cookieA, Map.of()).status(), blockedPath);
        }
        assertEquals(403, send("GET", "/headers", host, cookieA,
                Map.of("Sec-Fetch-Site", "same-site", "Sec-Fetch-Mode", "cors")).status(), "same-site fetch");
        assertEquals(403, send("POST", "/", host, cookieA,
                Map.of("Sec-Fetch-Site", "cross-site", "Sec-Fetch-Mode", "navigate")).status(), "cross-site form POST");

        signInAs(otherMemberUserAccount);
        Opened openedB = openPreview(workspaceB, 8000);
        previewIdB = openedB.previewId();
        cookieB = exchange(openedB);
        assertTrue(send("GET", "/", hostOf(previewIdB), cookieB, Map.of()).body().contains("hello from dev server on 8000"));
        assertEquals(404, send("GET", "/", host, cookieB, Map.of()).status(), "another user's cookie: 404");
        assertEquals(404, send("GET", "/", hostOf(previewIdB), cookieA, Map.of()).status());
    }

    @Test
    @Order(4)
    void aLocalhostOnlyDevServerIsReportedAndNotReachable() throws Exception {
        signInAs(memberUserAccount);
        Opened localhostOnly = openPreview(workspaceA, 5174);
        String cookie = exchange(localhostOnly);
        String status = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/workspaces/{id}/previews", workspaceA)).andReturn().getResponse().getContentAsString();
        assertEquals("LOCALHOST_ONLY", JsonPath.read(status, "$.previews[?(@.port==5174)].state").toString().replaceAll("[\\[\\]\"]", ""));
        assertEquals("OPEN", JsonPath.read(status, "$.previews[?(@.port==5173)].state").toString().replaceAll("[\\[\\]\"]", ""));
        assertTrue(status.contains("start the dev server with --host 0.0.0.0"));

        RawResponse notAnswering = send("GET", "/", hostOf(localhostOnly.previewId()), cookie, Map.of());
        assertEquals(502, notAnswering.status());
        assertTrue(notAnswering.body().contains("Dev server not answering"));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/v1/workspaces/{id}/previews/5174", workspaceA));
    }

    @Test
    @Order(5)
    void workspacesStillHaveNoInternetAndCannotReachEachOthersDevServers() {
        String addressA = workspaceContainerRuntime.containerAddressOn(containerA.get(),
                PackageNetworkNames.workspaceNetworkOf(workspaceA)).orElseThrow();
        String gatewayId = gatewayContainerId();
        String gatewayOnB = workspaceContainerRuntime.containerAddressOn(gatewayId,
                PackageNetworkNames.workspaceNetworkOf(workspaceB)).orElseThrow();

        assertTrue(python(containerA.get(), "urllib.request.urlopen('http://1.1.1.1', timeout=3)").startsWith("BLOCKED"),
                "no internet");
        assertTrue(python(containerA.get(), "socket.getaddrinfo('example.com', 80)").startsWith("BLOCKED"), "no DNS");
        assertTrue(python(containerB, "socket.create_connection(('" + addressA + "', 5173), 3)").startsWith("BLOCKED"),
                "B cannot reach A's dev server");
        // B can reach the gateway on its own network, but without the key it refuses (never A's page).
        String throughGateway = python(containerB, "print(urllib.request.urlopen(urllib.request.Request('http://"
                + gatewayOnB + ":8080/', headers={'X-SecureDev-Preview-Target': '" + addressA + ":5173', "
                + "'X-SecureDev-Preview-Key': 'guess'}), timeout=3).read())");
        assertTrue(throughGateway.startsWith("BLOCKED") && throughGateway.contains("403"), throughGateway);
    }

    @Test
    @Order(6)
    void aReplacedContainerClosesItsPreviewsTheGatewayLeavesAndOnlyTheNewAddressIsAllowed() throws Exception {
        signInAs(memberUserAccount);
        assertEquals(200, send("GET", "/big", hostOf(previewIdA), cookieA, Map.of()).status());
        String oldContainer = containerA.get();
        String network = PackageNetworkNames.workspaceNetworkOf(workspaceA);
        String oldAddress = workspaceContainerRuntime.containerAddressOn(oldContainer, network).orElseThrow();
        String gatewayId = gatewayContainerId();
        assertTrue(workspaceContainerRuntime.containerAddressOn(gatewayId, network).isPresent());

        // What WorkspaceContainerServiceImpl publishes before an env/image change or the idle reaper's stop.
        // ...always from inside the workspace's company (a request, the reaper or a start-up job).
        companyContext.runAs(companyId, () -> applicationEventPublisher.publishEvent(
                new WorkspaceContainerEndedEvent(workspaceA, "workspace container replaced")));
        assertEquals(404, send("GET", "/", hostOf(previewIdA), cookieA, Map.of()).status(), "its preview closed");
        assertTrue(workspaceContainerRuntime.containerAddressOn(gatewayId, network).isEmpty(), "the gateway left A's network");
        assertTrue(workspaceContainerRuntime.containerAddressOn(gatewayId, PackageNetworkNames.workspaceNetworkOf(workspaceB))
                .isPresent(), "B's preview is untouched");

        // Replaced (same name, so the old one goes first). Another container takes the freed address, so the new
        // workspace container gets a different one, and something else now sits on the old address.
        workspaceContainerRuntime.removeContainer(oldContainer);
        String occupier = startOccupier(network);
        containerA.set(startWorkspaceContainer(workspaceA));
        startDevServer(containerA.get(), 5173, "0.0.0.0");
        assertEquals(oldAddress, workspaceContainerRuntime.containerAddressOn(occupier, network).orElseThrow(),
                "the old address now belongs to another container");
        String newAddress = workspaceContainerRuntime.containerAddressOn(containerA.get(), network).orElseThrow();
        assertNotEquals(oldAddress, newAddress);

        Opened reopened = openPreview(workspaceA, 5173);
        String newCookie = exchange(reopened);
        assertTrue(send("GET", "/", hostOf(reopened.previewId()), newCookie, Map.of()).body().contains("hello from dev server on 5173"));
        PreviewGatewayEndpoint endpoint = previewGateway.endpoint().orElseThrow();
        assertEquals(403, gatewayDirect(endpoint, oldAddress + ":5173"),
                "the old address (now another container's) is not allowed");
        assertEquals(403, gatewayDirect(endpoint, newAddress + ":5174"), "nor another port of the new one");
        assertEquals(403, gatewayDirect(endpoint, "1.1.1.1:5173"), "nor anything else");
        assertEquals(200, gatewayDirect(endpoint, newAddress + ":5173"));

        List<String> closed = audit("PREVIEW_CLOSED");
        assertTrue(closed.stream().anyMatch(target -> target.matches(workspaceA
                + ": port 5173, [1-9]\\d* requests, [1-9]\\d* bytes \\(workspace container replaced\\)")), closed.toString());
        assertTrue(audit("PREVIEW_HIGH_VOLUME").contains(workspaceA + ": port 5173, over 97 KB in 10 min"),
                audit("PREVIEW_HIGH_VOLUME").toString());
        verify(workspaceContainerService, atLeastOnce()).recordWorkspaceContainerActivity(workspaceA);
    }

    @Test
    @Order(7)
    void turningPreviewOffAnswers403AndClosesEverything() throws Exception {
        signInAs(ownerUserAccount);
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put("/api/v1/projects/{id}/preview-settings", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"previewEnabled\":false}"));
        RawResponse turnedOff = send("GET", "/", hostOf(previewIdB), cookieB, Map.of());
        assertEquals(403, turnedOff.status());
        assertTrue(turnedOff.body().contains("turned off"));
        String gatewayId = gatewayContainerId();
        assertTrue(workspaceContainerRuntime.containerAddressOn(gatewayId, PackageNetworkNames.workspaceNetworkOf(workspaceB))
                .isEmpty(), "no previews left: the gateway is on no workspace network");
        String leakScan = String.join("\n", jdbcTemplate.queryForList("SELECT audit_target_description FROM audit_events "
                + "WHERE shared_project_id = ?", String.class, sharedProjectId));
        for (String neverAudited : List.of("/headers", "/big", "theme=dark", "hello from", "Bearer", cookieA, cookieB)) {
            assertFalse(leakScan.contains(neverAudited), neverAudited);
        }
    }

    // ---------- helpers: API ----------

    private record Opened(String previewId, String ticket) {
    }

    private Opened openPreview(String workspaceId, int port) throws Exception {
        String json = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/workspaces/{id}/previews", workspaceId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"port\":" + port + "}"))
                .andReturn().getResponse().getContentAsString();
        assertTrue(json.contains("previewUrl"), "open " + workspaceId + ":" + port + " -> " + json);
        String previewUrl = JsonPath.read(json, "$.previewUrl");
        return new Opened(JsonPath.read(json, "$.previewId"), previewUrl.substring(previewUrl.indexOf("ticket=") + 7));
    }

    private String exchange(Opened opened) throws IOException {
        RawResponse exchanged = send("GET", PreviewOrigins.OPEN_PATH + "?ticket=" + opened.ticket(), hostOf(opened.previewId()),
                null, Map.of());
        assertEquals(303, exchanged.status());
        String setCookie = exchanged.header("set-cookie");
        return setCookie.substring(0, setCookie.indexOf(';'));
    }

    private String hostOf(String previewId) {
        return previewId + ".preview.localhost:" + previewListener.port();
    }

    private String originOf(String previewId) {
        return "http://" + hostOf(previewId);
    }

    private List<String> audit(String auditEventType) {
        return jdbcTemplate.queryForList("SELECT audit_target_description FROM audit_events WHERE shared_project_id = ? "
                + "AND audit_event_type = ? ORDER BY audit_event_id", String.class, sharedProjectId, auditEventType);
    }

    private UserAccount registerUser(String githubLogin) {
        return testTenants.user(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(), githubLogin, null);
    }

    private UserAccount registerOwner(String githubLogin) {
        return testTenants.owner(companyId, NEXT_GITHUB_USER_ID.incrementAndGet(), githubLogin, null);
    }

    private void signInAs(UserAccount userAccount) {
        when(currentUserProvider.getCurrentUserAccountId()).thenReturn(userAccount.getUserAccountId());
    }

    // ---------- helpers: Docker ----------

    /** Any other container on that network (a workspace container may only join its own network). */
    private String startOccupier(String networkName) {
        try {
            Path occupierRoot = Files.createDirectories(TEST_ROOT.resolve("occupier"));
            Path occupierStorage = Files.createDirectories(occupierRoot.resolve("gateway"));
            Files.createDirectories(occupierStorage.resolve("logs"));
            Files.createDirectories(occupierStorage.resolve("crates"));
            Files.createDirectories(occupierStorage.resolve("maven"));
            return workspaceContainerRuntime.startInfrastructureContainer(
                    workspaceContainerSpecFactory.createInfrastructureContainerSpec(new com.securedev.backend.runtime.InfrastructureContainerRequest(
                            "itest-occ-" + RUN_ID, "securedev-package-gateway:1", "101", List.of(), occupierRoot,
                            occupierStorage, "/var/cache/securedev-gateway", networkName, List.of(), 0.5, 134_217_728L, 64,
                            Map.of("net.ipv4.ip_unprivileged_port_start", "0"))));
        } catch (IOException ioFailure) {
            throw new IllegalStateException(ioFailure);
        }
    }

    private String startWorkspaceContainer(String workspaceId) {
        return startWorkspaceContainer(workspaceId, workspaceId);
    }

    /** A hardened workspace container of {@code workspaceId} on the network of {@code networkWorkspaceId}. */
    private String startWorkspaceContainer(String workspaceId, String networkWorkspaceId) {
        companyContext.runAs(companyId, () -> workspaceCacheStore.writeCargoPackageSource(workspaceId));
        // Feature O1: the work tree lives in the company's folder (data/<companyId>/workspaces).
        Path workTree = companyFolders.folderOf(companyId, com.securedev.backend.company.CompanyFolders.WORKSPACES)
                .resolve(workspaceId);
        try {
            Files.createDirectories(workTree);
            Files.writeString(workTree.resolve("devserver.py"), DEV_SERVER);
        } catch (IOException ioFailure) {
            throw new IllegalStateException(ioFailure);
        }
        String containerId = workspaceContainerRuntime.createContainer(workspaceContainerSpecFactory.createWorkspaceContainerSpec(
                new WorkspaceContainerRequest(companyId, workspaceId, workTree,
                        WorkspaceContainerImage.BASE, TEST_ROOT.resolve("toolchain-store/linux"),
                        List.of(), PackageNetworkNames.workspaceNetworkOf(networkWorkspaceId))));
        createdContainers.add(containerId);
        workspaceContainerRuntime.startContainer(containerId);
        return containerId;
    }

    private void startDevServer(String containerId, int port, String bindAddress) {
        ContainerCommandResult started = workspaceContainerRuntime.runCommandInContainer(containerId, "1000:1000", "/workspace",
                List.of("bash", "-lc", "setsid nohup python3 /workspace/devserver.py " + port + " " + bindAddress
                        + " >/tmp/dev-" + port + ".log 2>&1 < /dev/null & for i in $(seq 100); do python3 -c \"import socket; "
                        + "socket.create_connection(('" + bindAddress.replace("0.0.0.0", "127.0.0.1") + "', " + port
                        + "), 0.2)\" 2>/dev/null && echo LISTENING && exit 0; sleep 0.1; done; echo NOT-LISTENING"),
                Duration.ofSeconds(30), 10_000);
        assertTrue(started.output().contains("LISTENING") && !started.output().contains("NOT-LISTENING"), started.output());
    }

    /** Runs a python statement in the container: "OK…" or "BLOCKED <error>". */
    private String python(String containerId, String statement) {
        ContainerCommandResult result = workspaceContainerRuntime.runCommandInContainer(containerId, "1000:1000", "/workspace",
                List.of("python3", "-c", "import socket, urllib.request\ntry:\n    " + statement
                        + "\n    print('OK')\nexcept Exception as e:\n    print('BLOCKED', e)"),
                Duration.ofSeconds(20), 10_000);
        return result.output().trim();
    }

    private String gatewayContainerId() {
        return workspaceContainerRuntime.findInfrastructureContainers("itest-preview-" + RUN_ID).getFirst().containerId();
    }

    /** As the backend would send it (with the key), straight to the published gateway port. */
    private static int gatewayDirect(PreviewGatewayEndpoint endpoint, String target) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + endpoint.hostPort() + "/"))
                .header(PreviewGatewayImpl.KEY_HEADER, endpoint.key()).header(PreviewGatewayImpl.TARGET_HEADER, target)
                .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    // ---------- helpers: raw HTTP/WebSocket, so the Host header is exactly what a browser sends ----------

    private record RawResponse(int status, List<String> headerLines, String body) {
        String header(String name) {
            List<String> values = headers(name);
            return values.isEmpty() ? null : values.getFirst();
        }

        List<String> headers(String name) {
            List<String> values = new ArrayList<>();
            for (String headerLine : headerLines) {
                int colon = headerLine.indexOf(':');
                if (colon > 0 && headerLine.substring(0, colon).trim().toLowerCase(Locale.ROOT).equals(name)) {
                    values.add(headerLine.substring(colon + 1).trim());
                }
            }
            return values;
        }
    }

    private RawResponse send(String method, String pathAndQuery, String host, String cookie, Map<String, String> headers)
            throws IOException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), previewListener.port())) {
            socket.setSoTimeout(30_000);
            StringBuilder request = new StringBuilder(method + " " + pathAndQuery + " HTTP/1.1\r\nHost: " + host
                    + "\r\nConnection: close\r\n");
            if (cookie != null) {
                request.append("Cookie: ").append(cookie).append("\r\n");
            }
            headers.forEach((name, value) -> request.append(name).append(": ").append(value).append("\r\n"));
            if (!method.equals("GET")) {
                request.append("Content-Length: 0\r\n");
            }
            socket.getOutputStream().write(request.append("\r\n").toString().getBytes(StandardCharsets.US_ASCII));
            ByteArrayOutputStream received = new ByteArrayOutputStream();
            socket.getInputStream().transferTo(received);
            String raw = received.toString(StandardCharsets.UTF_8);
            int headerEnd = raw.indexOf("\r\n\r\n");
            String[] headerLines = raw.substring(0, headerEnd).split("\r\n");
            return new RawResponse(Integer.parseInt(headerLines[0].split(" ")[1]),
                    List.of(headerLines).subList(1, headerLines.length), raw.substring(headerEnd + 4));
        }
    }

    private record WebSocketResult(int status, String protocol, String echo) {
    }

    private WebSocketResult webSocketEcho(String host, String cookie, String origin, String protocol, String text)
            throws IOException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), previewListener.port())) {
            socket.setSoTimeout(15_000);
            byte[] keyBytes = new byte[16];
            new SecureRandom().nextBytes(keyBytes);
            String request = "GET /hmr HTTP/1.1\r\nHost: " + host + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: " + Base64.getEncoder().encodeToString(keyBytes) + "\r\n"
                    + "Origin: " + origin + "\r\nCookie: " + cookie + "\r\nSec-Fetch-Site: same-origin\r\n"
                    + "Sec-Fetch-Mode: websocket\r\n" + (protocol == null ? "" : "Sec-WebSocket-Protocol: " + protocol + "\r\n")
                    + "\r\n";
            OutputStream outputStream = socket.getOutputStream();
            outputStream.write(request.getBytes(StandardCharsets.US_ASCII));
            InputStream inputStream = socket.getInputStream();
            String responseHead = readHead(inputStream);
            int status = Integer.parseInt(responseHead.split(" ")[1]);
            if (status != 101) {
                return new WebSocketResult(status, null, null);
            }
            String chosenProtocol = null;
            for (String line : responseHead.split("\r\n")) {
                if (line.toLowerCase(Locale.ROOT).startsWith("sec-websocket-protocol:")) {
                    chosenProtocol = line.substring(line.indexOf(':') + 1).trim();
                }
            }
            byte[] payload = text.getBytes(StandardCharsets.UTF_8);
            byte[] mask = {1, 2, 3, 4};
            ByteArrayOutputStream frame = new ByteArrayOutputStream();
            frame.write(0x81);
            frame.write(0x80 | payload.length);
            frame.write(mask);
            for (int index = 0; index < payload.length; index++) {
                frame.write(payload[index] ^ mask[index % 4]);
            }
            outputStream.write(frame.toByteArray());
            int first = inputStream.read();
            int length = inputStream.read() & 0x7f;
            byte[] echoed = inputStream.readNBytes(length);
            assertEquals(0x81, first, "a text frame");
            return new WebSocketResult(status, chosenProtocol, new String(echoed, StandardCharsets.UTF_8));
        }
    }

    private static String readHead(InputStream inputStream) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int matched = 0;
        byte[] end = {'\r', '\n', '\r', '\n'};
        while (matched < 4) {
            int next = inputStream.read();
            if (next < 0) {
                break;
            }
            head.write(next);
            matched = next == end[matched] ? matched + 1 : (next == '\r' ? 1 : 0);
        }
        return head.toString(StandardCharsets.US_ASCII);
    }
}
