package com.securedev.backend.preview;

import com.securedev.backend.company.TestTenants;
import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.runtime.ContainerCommandResult;
import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerSpec;
import com.securedev.backend.terminal.RunningWorkspaceContainer;
import com.securedev.backend.terminal.WorkspaceContainerService;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.workspace.Workspace;
import com.securedev.backend.workspace.WorkspaceDeletedEvent;
import com.securedev.backend.workspace.WorkspaceRepository;
import com.securedev.backend.workspace.WorkspaceStatus;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature I4 Part 1: the owner's switch, opening/listing/closing previews (workspace user only, allowed ports,
 * limit), and the preview origin (ticket → host-only cookie, fixed pages, never the API or its session).
 * In-memory Docker; the preview listener is simulated by the request's local port.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(WorkspacePreviewApiTest.FakeDockerConfiguration.class)
class WorkspacePreviewApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final AtomicLong NEXT_GITHUB_USER_ID = new AtomicLong(999_300L);
    private static final String COOKIE = PreviewOriginHandlerImpl.PREVIEW_COOKIE_NAME;
    /** 5173 on 127.0.0.1 (vite), 5000 on 0.0.0.0 (express), 27017 on 127.0.0.1 (mongo), 80 on 0.0.0.0. */
    private static final String SOCKET_TABLES = """
              sl  local_address rem_address   st
               0: 0100007F:1435 00000000:0000 0A 0
               1: 00000000:1388 00000000:0000 0A 0
               2: 0100007F:6989 00000000:0000 0A 0
               3: 00000000:0050 00000000:0000 0A 0
            """;

    @TestConfiguration
    static class FakeDockerConfiguration {
        @Bean
        @Primary
        FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime() {
            return new FakeWorkspaceContainerRuntime();
        }
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserAccountService userAccountService;
    @Autowired
    private SharedProjectRepository sharedProjectRepository;
    @Autowired
    private WorkspaceRepository workspaceRepository;
    @Autowired
    private PreviewListener previewListener;
    @Autowired
    private FakeWorkspaceContainerRuntime fakeWorkspaceContainerRuntime;
    @Autowired
    private ApplicationEventPublisher applicationEventPublisher;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;
    @MockitoBean
    private GithubAppClient githubAppClient;
    @MockitoBean
    private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;
    @MockitoBean
    private WorkspaceContainerService workspaceContainerService;

    private UserAccount ownerUserAccount;
    private UserAccount memberUserAccount;
    private UserAccount otherMemberUserAccount;
    private UserAccount strangerUserAccount;
    private Long sharedProjectId;
    private String memberWorkspaceId;
    private String otherMemberWorkspaceId;

    @BeforeEach
    void projectWithTwoMemberWorkspaces() throws Exception {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        ownerUserAccount = registerOwner("pv-owner-" + uniqueSuffix);
        memberUserAccount = registerUser("pv-member-" + uniqueSuffix);
        otherMemberUserAccount = registerUser("pv-other-" + uniqueSuffix);
        strangerUserAccount = registerUser("pv-stranger-" + uniqueSuffix);
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.of(1L));
        testTenants.linkGithubInstallation(companyId, 1L);
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppClient.getUserRepositoryPermission(anyString(), anyString(), anyString(), anyString())).thenReturn("admin");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");

        signInAs(ownerUserAccount);
        String projectJson = mockMvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"githubRepoOwner\":\"pv-org\",\"githubRepoName\":\"pv-repo-" + uniqueSuffix + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        sharedProjectId = ((Number) JsonPath.read(projectJson, "$.sharedProjectId")).longValue();
        for (UserAccount member : new UserAccount[] {memberUserAccount, otherMemberUserAccount}) {
            mockMvc.perform(post("/api/v1/projects/{id}/members", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"githubLogin\":\"" + member.getGithubLogin() + "\",\"sharedFolderPath\":\"frontend\"}"))
                    .andExpect(status().isCreated());
        }
        memberWorkspaceId = createReadyWorkspace("ws-pm" + uniqueSuffix, memberUserAccount);
        otherMemberWorkspaceId = createReadyWorkspace("ws-po" + uniqueSuffix, otherMemberUserAccount);

        String containerId = fakeWorkspaceContainerRuntime.createContainer(minimalWorkspaceSpec(memberWorkspaceId));
        fakeWorkspaceContainerRuntime.startContainer(containerId);
        RunningWorkspaceContainer running = new RunningWorkspaceContainer(memberWorkspaceId, containerId, sharedProjectId);
        when(workspaceContainerService.ensureWorkspaceContainerRunning(any(), anyString())).thenReturn(running);
        when(workspaceContainerService.findRunningWorkspaceContainer(memberWorkspaceId)).thenReturn(Optional.of(running));
        fakeWorkspaceContainerRuntime.respondToCommandsWith((command, timeout, maxOutputBytes) ->
                new ContainerCommandResult(0, SOCKET_TABLES, false, false));
    }

    // ---------- the owner's switch ----------

    @Test
    void previewIsOffByDefaultAndOnlyTheOwnerTurnsItOnAndOff() throws Exception {
        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/projects/{id}/preview-settings", sharedProjectId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.previewEnabled").value(false));
        mockMvc.perform(put("/api/v1/projects/{id}/preview-settings", sharedProjectId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"previewEnabled\":true}")).andExpect(status().isForbidden());
        signInAs(strangerUserAccount);
        mockMvc.perform(get("/api/v1/projects/{id}/preview-settings", sharedProjectId)).andExpect(status().isNotFound());

        setPreview(true);
        setPreview(true); // unchanged: no second audit entry
        signInAs(ownerUserAccount);
        mockMvc.perform(put("/api/v1/projects/{id}/preview-settings", sharedProjectId)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
        setPreview(false);

        assertEquals(List.of("preview turned on", "preview turned off"), auditTargets(AuditEventType.PREVIEW_SETTING_CHANGED));
    }

    // ---------- opening ----------

    @Test
    void openingNeedsPreviewOnTheOwnWorkspaceAnAllowedPortAndRespectsTheLimit() throws Exception {
        signInAs(memberUserAccount);
        openPreview(memberWorkspaceId, 5173).andExpect(status().isForbidden());

        setPreview(true);
        signInAs(ownerUserAccount);
        mockMvc.perform(put("/api/v1/projects/{id}/services", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"services\":[{\"name\":\"mongo:7\"}]}")).andExpect(status().isOk());
        signInAs(memberUserAccount);
        for (int refusedPort : new int[] {80, 1023, 65536, 0}) {
            openPreview(memberWorkspaceId, refusedPort).andExpect(status().isBadRequest());
        }
        mockMvc.perform(post("/api/v1/workspaces/{id}/previews", memberWorkspaceId).contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isBadRequest());
        openPreview(memberWorkspaceId, 27017).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Port 27017 belongs to the project's mongo service and cannot be previewed"));

        MvcResult opened = openPreview(memberWorkspaceId, 5173).andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store")).andReturn();
        String previewId = JsonPath.read(opened.getResponse().getContentAsString(), "$.previewId");
        String previewUrl = JsonPath.read(opened.getResponse().getContentAsString(), "$.previewUrl");
        assertTrue(previewId.matches("[a-z2-7]{20}"), previewId);
        assertTrue(previewUrl.matches("http://" + previewId + "\\.preview\\.localhost:\\d+/__securedev/preview-open\\?ticket=[A-Za-z0-9_-]{43}"),
                "own origin, never the API's: " + previewUrl.replaceAll("ticket=.*", "ticket=…"));
        String reopenedJson = openPreview(memberWorkspaceId, 5173).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        assertEquals(previewId, JsonPath.read(reopenedJson, "$.previewId"), "same port: same preview");
        assertNotEquals(previewUrl, JsonPath.read(reopenedJson, "$.previewUrl"), "with a new ticket");

        openPreview(memberWorkspaceId, 5000).andExpect(status().isCreated());
        openPreview(memberWorkspaceId, 3000).andExpect(status().isCreated());
        openPreview(memberWorkspaceId, 4000).andExpect(status().isConflict());

        signInAs(otherMemberUserAccount);
        openPreview(memberWorkspaceId, 5173).andExpect(status().isNotFound());
        signInAs(ownerUserAccount);
        openPreview(memberWorkspaceId, 5173).andExpect(status().isNotFound());

        assertEquals(List.of(memberWorkspaceId + ": port 5173", memberWorkspaceId + ": port 5000",
                memberWorkspaceId + ": port 3000"), auditTargets(AuditEventType.PREVIEW_OPENED));
    }

    // ---------- status ----------

    @Test
    void statusShowsEachPreviewsStateAndTheListeningPortsToTheWorkspaceUserOnly() throws Exception {
        setPreview(true);
        signInAs(ownerUserAccount);
        mockMvc.perform(put("/api/v1/projects/{id}/services", sharedProjectId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"services\":[{\"name\":\"mongo:7\"}]}")).andExpect(status().isOk());
        signInAs(memberUserAccount);
        for (int port : new int[] {5000, 5173, 4000}) {
            openPreview(memberWorkspaceId, port).andExpect(status().isCreated());
        }

        mockMvc.perform(get("/api/v1/workspaces/{id}/previews", memberWorkspaceId))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.previewEnabled").value(true))
                .andExpect(jsonPath("$.containerRunning").value(true))
                .andExpect(jsonPath("$.previews[0].port").value(4000))
                .andExpect(jsonPath("$.previews[0].state").value("NOT_LISTENING"))
                .andExpect(jsonPath("$.previews[0].hint").doesNotExist())
                .andExpect(jsonPath("$.previews[1].port").value(5000))
                .andExpect(jsonPath("$.previews[1].state").value("OPEN"))
                .andExpect(jsonPath("$.previews[2].port").value(5173))
                .andExpect(jsonPath("$.previews[2].state").value("LOCALHOST_ONLY"))
                .andExpect(jsonPath("$.previews[2].hint").value("start the dev server with --host 0.0.0.0"))
                // 80 (below 1024) and 27017 (the mongo service) are not listed
                .andExpect(jsonPath("$.listeningPorts.length()").value(2))
                .andExpect(jsonPath("$.listeningPorts[0].port").value(5000))
                .andExpect(jsonPath("$.listeningPorts[0].localhostOnly").value(false))
                .andExpect(jsonPath("$.listeningPorts[1].port").value(5173))
                .andExpect(jsonPath("$.listeningPorts[1].localhostOnly").value(true));
        assertEquals(List.of("cat", "/proc/net/tcp", "/proc/net/tcp6"),
                fakeWorkspaceContainerRuntime.ranCommands().getLast(), "socket tables only");

        when(workspaceContainerService.findRunningWorkspaceContainer(memberWorkspaceId)).thenReturn(Optional.empty());
        mockMvc.perform(get("/api/v1/workspaces/{id}/previews", memberWorkspaceId))
                .andExpect(jsonPath("$.containerRunning").value(false))
                .andExpect(jsonPath("$.previews[1].state").value("NOT_LISTENING"))
                .andExpect(jsonPath("$.listeningPorts").isEmpty());

        signInAs(ownerUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/previews", memberWorkspaceId)).andExpect(status().isNotFound());
        signInAs(otherMemberUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/previews", memberWorkspaceId)).andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/v1/workspaces/{id}/previews/5173", memberWorkspaceId)).andExpect(status().isNotFound());
    }

    // ---------- the preview origin ----------

    @Test
    void aTicketBecomesAHostOnlyHttpOnlyCookieOnceOnItsOwnPreviewHost() throws Exception {
        setPreview(true);
        signInAs(memberUserAccount);
        Opened first = open(memberWorkspaceId, 5173);
        Opened second = open(memberWorkspaceId, 5000);

        mockMvc.perform(previewRequest(first.previewId, "/__securedev/preview-open?ticket=" + second.ticket))
                .andExpect(status().isNotFound()); // another preview's ticket: refused (and spent)
        mockMvc.perform(previewRequest(second.previewId, "/__securedev/preview-open?ticket=" + second.ticket))
                .andExpect(status().isNotFound());

        MvcResult exchanged = mockMvc.perform(previewRequest(first.previewId, "/__securedev/preview-open?ticket=" + first.ticket))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andReturn();
        String setCookie = exchanged.getResponse().getHeader("Set-Cookie");
        // (The mock response re-renders Set-Cookie; the exact header on the wire is checked in PreviewListenerTest.)
        assertTrue(setCookie.matches(COOKIE + "=[A-Za-z0-9_-]{43};.*"));
        List<String> cookieAttributes = List.of(setCookie.split(";\\s*"));
        assertTrue(cookieAttributes.containsAll(List.of("Path=/", "Max-Age=28800", "HttpOnly", "SameSite=Lax")),
                "HttpOnly, Lax, 8 h");
        assertTrue(cookieAttributes.stream().noneMatch(attribute -> attribute.toLowerCase().startsWith("domain")),
                "host-only: no Domain");
        assertEquals(1, exchanged.getResponse().getHeaders("Set-Cookie").size(), "never a session cookie");
        assertNull(exchanged.getRequest().getSession(false), "no session on the preview origin");
        mockMvc.perform(previewRequest(first.previewId, "/__securedev/preview-open?ticket=" + first.ticket))
                .andExpect(status().isNotFound()); // single use
        mockMvc.perform(previewRequest(first.previewId, "/__securedev/preview-open").with(request -> {
            request.setMethod("POST");
            return request;
        })).andExpect(status().isNotFound());

        Cookie previewCookie = new Cookie(COOKIE, cookieValueOf(setCookie));
        mockMvc.perform(previewRequest(first.previewId, "/").cookie(previewCookie))
                .andExpect(status().isServiceUnavailable()) // Part 2 forwards here
                .andExpect(header().string("X-Robots-Tag", "noindex, nofollow"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Security-Policy",
                        "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'"));
        mockMvc.perform(previewRequest(second.previewId, "/").cookie(previewCookie))
                .andExpect(status().isNotFound()); // bound to its own preview host
        mockMvc.perform(previewRequest(first.previewId, "/")).andExpect(status().isNotFound())
                .andExpect(content().contentType("text/html;charset=UTF-8"));
        mockMvc.perform(previewRequest(first.previewId, "/").cookie(new Cookie(COOKIE, "x".repeat(43))))
                .andExpect(status().isNotFound());
    }

    @Test
    void theApiAndItsSessionNeverAnswerOnThePreviewOriginAndPreviewHostsNeverReachTheApi() throws Exception {
        setPreview(true);
        signInAs(memberUserAccount);
        Opened opened = open(memberWorkspaceId, 5173);
        MockHttpSession apiSession = new MockHttpSession();

        // API routes on the preview listener: the fixed preview page, not the API (even with a session).
        mockMvc.perform(previewRequest(opened.previewId, "/api/v1/workspaces/" + memberWorkspaceId + "/previews")
                        .session(apiSession).cookie(new Cookie("JSESSIONID", apiSession.getId())))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType("text/html;charset=UTF-8"))
                .andExpect(header().doesNotExist("Set-Cookie"));
        mockMvc.perform(previewRequest(opened.previewId, "/api/v1/projects/" + sharedProjectId + "/preview-settings")
                .with(request -> {
                    request.setMethod("PUT");
                    return request;
                }).contentType(MediaType.APPLICATION_JSON).content("{\"previewEnabled\":false}"))
                .andExpect(status().isNotFound());
        signInAs(ownerUserAccount);
        mockMvc.perform(get("/api/v1/projects/{id}/preview-settings", sharedProjectId))
                .andExpect(jsonPath("$.previewEnabled").value(true));

        // Not a preview host on the preview listener (e.g. localhost:8081, where the API cookie WOULD be sent).
        mockMvc.perform(get("/").with(onPreviewListener("localhost")).cookie(new Cookie("JSESSIONID", "abc")))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/").with(onPreviewListener("evil.example"))).andExpect(status().isNotFound());

        // A preview host on the API listener: never the API.
        signInAs(memberUserAccount);
        mockMvc.perform(get("/api/v1/workspaces/{id}/previews", memberWorkspaceId).with(request -> {
            request.setServerName(opened.previewId + ".preview.localhost");
            return request;
        })).andExpect(status().isNotFound()).andExpect(content().contentType("text/html;charset=UTF-8"));
    }

    // ---------- closing ----------

    @Test
    void closingTurningOffAndDeletingTheWorkspaceEndPreviews() throws Exception {
        setPreview(true);
        signInAs(memberUserAccount);
        Opened byUser = open(memberWorkspaceId, 5173);
        Cookie byUserCookie = exchange(byUser);
        mockMvc.perform(delete("/api/v1/workspaces/{id}/previews/5173", memberWorkspaceId)).andExpect(status().isNoContent());
        mockMvc.perform(delete("/api/v1/workspaces/{id}/previews/5173", memberWorkspaceId)).andExpect(status().isNotFound());
        mockMvc.perform(previewRequest(byUser.previewId, "/").cookie(byUserCookie)).andExpect(status().isNotFound());

        Opened beforeTurnOff = open(memberWorkspaceId, 5173);
        Cookie beforeTurnOffCookie = exchange(beforeTurnOff);
        Opened unusedTicket = open(memberWorkspaceId, 5000);
        setPreview(false);
        mockMvc.perform(previewRequest(beforeTurnOff.previewId, "/").cookie(beforeTurnOffCookie))
                .andExpect(status().isForbidden()).andExpect(content().string(org.hamcrest.Matchers.containsString("turned off")));
        mockMvc.perform(previewRequest(unusedTicket.previewId, "/__securedev/preview-open?ticket=" + unusedTicket.ticket))
                .andExpect(status().isNotFound());
        signInAs(memberUserAccount);
        openPreview(memberWorkspaceId, 5173).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/workspaces/{id}/previews", memberWorkspaceId)).andExpect(jsonPath("$.previews").isEmpty());
        setPreview(true);
        mockMvc.perform(previewRequest(beforeTurnOff.previewId, "/").cookie(beforeTurnOffCookie))
                .andExpect(status().isNotFound()); // on again: the old preview stays closed

        signInAs(memberUserAccount);
        Opened beforeDelete = open(memberWorkspaceId, 5173);
        applicationEventPublisher.publishEvent(new WorkspaceDeletedEvent(memberWorkspaceId, sharedProjectId));
        mockMvc.perform(previewRequest(beforeDelete.previewId, "/__securedev/preview-open?ticket=" + beforeDelete.ticket))
                .andExpect(status().isNotFound());

        List<String> closed = auditTargets(AuditEventType.PREVIEW_CLOSED);
        assertEquals(4, closed.size(), closed.toString());
        assertEquals(memberWorkspaceId + ": port 5173, 0 requests, 0 bytes (closed by user)", closed.get(0));
        assertEquals(java.util.Set.of(memberWorkspaceId + ": port 5173, 0 requests, 0 bytes (preview turned off)",
                memberWorkspaceId + ": port 5000, 0 requests, 0 bytes (preview turned off)"),
                java.util.Set.copyOf(closed.subList(1, 3)), "the two turned-off closes, in any order");
        assertEquals(memberWorkspaceId + ": port 5173, 0 requests, 0 bytes (workspace deleted)", closed.get(3));
        assertFalse(String.join("\n", closed).contains("ticket"));
    }

    // ---------- helpers ----------

    private record Opened(String previewId, String ticket) {
    }

    private Opened open(String workspaceId, int port) throws Exception {
        String json = openPreview(workspaceId, port).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String previewUrl = JsonPath.read(json, "$.previewUrl");
        return new Opened(JsonPath.read(json, "$.previewId"), previewUrl.substring(previewUrl.indexOf("ticket=") + 7));
    }

    private Cookie exchange(Opened opened) throws Exception {
        String setCookie = mockMvc.perform(previewRequest(opened.previewId, "/__securedev/preview-open?ticket=" + opened.ticket))
                .andExpect(status().isSeeOther()).andReturn().getResponse().getHeader("Set-Cookie");
        return new Cookie(COOKIE, cookieValueOf(setCookie));
    }

    private org.springframework.test.web.servlet.ResultActions openPreview(String workspaceId, int port) throws Exception {
        return mockMvc.perform(post("/api/v1/workspaces/{id}/previews", workspaceId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"port\":" + port + "}"));
    }

    private void setPreview(boolean previewEnabled) throws Exception {
        Long signedIn = currentUserProvider.getCurrentUserAccountId();
        signInAs(ownerUserAccount);
        mockMvc.perform(put("/api/v1/projects/{id}/preview-settings", sharedProjectId)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"previewEnabled\":" + previewEnabled + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.previewEnabled").value(previewEnabled));
        if (signedIn != null) {
            when(currentUserProvider.getCurrentUserAccountId()).thenReturn(signedIn);
        }
    }

    /** A request that arrived on the preview listener for this host. */
    private MockHttpServletRequestBuilder previewRequest(String previewId, String pathAndQuery) {
        return get(pathAndQuery).with(onPreviewListener(previewId + ".preview.localhost"));
    }

    private RequestPostProcessor onPreviewListener(String hostName) {
        return request -> {
            request.setLocalPort(previewListener.port());
            request.setServerName(hostName);
            return request;
        };
    }

    private static String cookieValueOf(String setCookie) {
        return setCookie.substring(COOKIE.length() + 1, setCookie.indexOf(';'));
    }

    private List<String> auditTargets(AuditEventType auditEventType) {
        return jdbcTemplate.queryForList("SELECT audit_target_description FROM audit_events WHERE shared_project_id = ? "
                + "AND audit_event_type = ? ORDER BY audit_event_id", String.class, sharedProjectId, auditEventType.name());
    }

    private String createReadyWorkspace(String workspaceId, UserAccount userAccount) throws Exception {
        Path workTree = Files.createDirectories(Files.createTempDirectory("securedev-preview-api").resolve(workspaceId));
        Workspace workspace = new Workspace(workspaceId, sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).orElseThrow(),
                userAccount, workTree.toString());
        workspace.setStatus(WorkspaceStatus.READY);
        workspaceRepository.save(workspace);
        return workspaceId;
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

    private static WorkspaceContainerSpec minimalWorkspaceSpec(String workspaceId) {
        return new WorkspaceContainerSpec("securedev-" + workspaceId, "securedev-base:1", workspaceId, "1000:1000",
                "/workspace", List.of("sleep", "infinity"), List.of(),
                Map.of("managed-by", "securedev", "securedev.workspace-id", workspaceId), List.of(), Map.of(), "none",
                true, List.of("ALL"), List.of(), 1, 1, 1, 1);
    }
}
