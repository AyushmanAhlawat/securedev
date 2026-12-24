package com.securedev.backend.isolation;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.alert.AlertService;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.company.TestTenants;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.isolation.TwoCompanyFixture.CompanyWorld;
import com.securedev.backend.project.ProjectMemberRepository;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.workspace.WorkspaceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Feature O5: every API endpoint, called with company A's session against company B's ids, answers 404 — the same
 * answer as for an id that does not exist, so nothing hints that B's record is there — and B's rows stay as they
 * were. Endpoints without a foreign id answer with A's data only (none of B's words). The endpoint list comes from
 * the controllers: a new endpoint fails this test until it is added to the matrix.
 */
@SpringBootTest
@AutoConfigureMockMvc
class CrossCompanyEndpointMatrixTest {

    private static final Path ROOT = TwoCompanyFixture.createRootDirectory();
    private static final String MISSING_NUMBER = "987654321";

    /** How an endpoint is checked. Templates use {P} project, {W} workspace, {M} project member, {N} project message,
     *  {U} user, {R} custom role, {I} invite, {S} session, {L} alert, {T} installation, {X} test run, {RO}/{RN}
     *  repository owner and name — B's, or ids that do not exist; {aP}/{aU}/{aW} are A's own project, user, workspace. */
    private sealed interface Probe permits Foreign, ForeignInBody, Own, Open {
    }

    /** B's id in the request body (or GitHub state): checked against A's own records first, so the answer is the
     *  one a missing id gets (a refusal, not necessarily 404) — never a success, never a hint. */
    private record ForeignInBody(String request) implements Probe {
    }

    /** Must answer 404, exactly as for a missing id; each template is one request (path?query + body). */
    private record Foreign(List<String> requests) implements Probe {
    }

    /** No foreign id: answers about A only. */
    private record Own(String request) implements Probe {
    }

    /** Not signed-in API (sign-in, sign-up, webhooks, OAuth): covered where it says. */
    private record Open(String coveredBy) implements Probe {
    }

    private static Foreign foreign(String... requests) {
        return new Foreign(List.of(requests));
    }

    private static final String W = "/api/v1/workspaces/{W}";
    private static final String P = "/api/v1/projects/{P}";

    private static final Map<String, Probe> MATRIX = new TreeMap<>(Map.ofEntries(
            // ---------- projects ----------
            Map.entry("GET /api/v1/projects", new Own("GET /api/v1/projects")),
            Map.entry("POST /api/v1/projects", new ForeignInBody("POST /api/v1/projects {\"githubRepoOwner\":\"{RO}\",\"githubRepoName\":\"{RN}\"}")),
            Map.entry("GET /api/v1/projects/{sharedProjectId}", foreign("GET " + P)),
            Map.entry("GET /api/v1/projects/{projectId}/overview", foreign("GET " + P + "/overview")),
            Map.entry("GET /api/v1/projects/{sharedProjectId}/members", foreign("GET " + P + "/members")),
            Map.entry("POST /api/v1/projects/{sharedProjectId}/members", foreign(
                    "POST " + P + "/members {\"userAccountId\":{aU},\"sharedFolderPath\":\"src\"}",
                    "POST /api/v1/projects/{aP}/members {\"userAccountId\":{U},\"sharedFolderPath\":\"src\"}")),
            Map.entry("PUT /api/v1/projects/{sharedProjectId}/members/{projectMemberId}", foreign(
                    "PUT " + P + "/members/{M} {\"sharedFolderPath\":\"docs\"}",
                    "PUT /api/v1/projects/{aP}/members/{M} {\"sharedFolderPath\":\"docs\"}")),
            Map.entry("DELETE /api/v1/projects/{sharedProjectId}/members/{projectMemberId}", foreign(
                    "DELETE " + P + "/members/{M}", "DELETE /api/v1/projects/{aP}/members/{M}")),
            // ---------- Feature M: messages ({N} = B's project message, {L} = B's inbox row) ----------
            Map.entry("POST /api/v1/messages", foreign(
                    "POST /api/v1/messages {\"level\":\"INFO\",\"audience\":\"PROJECT\",\"projectId\":{P},\"subject\":\"s\"}",
                    "POST /api/v1/messages {\"level\":\"INFO\",\"audience\":\"USERS\",\"userIds\":[{U}],\"subject\":\"s\"}",
                    "POST /api/v1/messages {\"level\":\"INFO\",\"subject\":\"s\",\"replyToMessageId\":{N}}")),
            Map.entry("GET /api/v1/messages/inbox", new Own("GET /api/v1/messages/inbox")),
            Map.entry("GET /api/v1/messages/sent", new Own("GET /api/v1/messages/sent")),
            Map.entry("GET /api/v1/messages/unread-counts", new Own("GET /api/v1/messages/unread-counts")),
            Map.entry("POST /api/v1/messages/inbox/read", new Own("POST /api/v1/messages/inbox/read")),
            Map.entry("POST /api/v1/messages/inbox/{itemId}/read", foreign("POST /api/v1/messages/inbox/{L}/read")),
            Map.entry("GET /api/v1/messages/compose-options", new Own("GET /api/v1/messages/compose-options")),
            Map.entry("GET /api/v1/messages/conversations/{userId}", foreign("GET /api/v1/messages/conversations/{U}")),
            Map.entry("GET /api/v1/projects/{projectId}/channel", foreign("GET " + P + "/channel")),
            Map.entry("GET /api/v1/messages/mutes", new Own("GET /api/v1/messages/mutes")),
            Map.entry("PUT /api/v1/messages/mutes/{kind}/{targetId}", foreign(
                    "PUT /api/v1/messages/mutes/project/{P}", "PUT /api/v1/messages/mutes/sender/{U}")),
            Map.entry("DELETE /api/v1/messages/mutes/{kind}/{targetId}", foreign(
                    "DELETE /api/v1/messages/mutes/project/{P}", "DELETE /api/v1/messages/mutes/sender/{U}")),
            Map.entry("GET /api/v1/projects/{sharedProjectId}/anti-leak-settings", foreign("GET " + P + "/anti-leak-settings")),
            Map.entry("PUT /api/v1/projects/{sharedProjectId}/anti-leak-settings", foreign(
                    "PUT " + P + "/anti-leak-settings {\"copyLineLimit\":200,\"watermarkEnabled\":false}")),
            Map.entry("GET /api/v1/projects/{sharedProjectId}/audit-events", foreign("GET " + P + "/audit-events")),
            Map.entry("GET /api/v1/projects/{sharedProjectId}/build-files", foreign("GET " + P + "/build-files")),
            Map.entry("PUT /api/v1/projects/{sharedProjectId}/build-files", foreign(
                    "PUT " + P + "/build-files {\"fileNames\":[\"pom.xml\"]}")),
            Map.entry("GET /api/v1/projects/{sharedProjectId}/package-requests", foreign("GET " + P + "/package-requests")),
            Map.entry("GET /api/v1/projects/{sharedProjectId}/preview-settings", foreign("GET " + P + "/preview-settings")),
            Map.entry("PUT /api/v1/projects/{sharedProjectId}/preview-settings", foreign(
                    "PUT " + P + "/preview-settings {\"previewEnabled\":false}")),
            Map.entry("GET /api/v1/projects/{sharedProjectId}/services", foreign("GET " + P + "/services")),
            Map.entry("PUT /api/v1/projects/{sharedProjectId}/services", foreign(
                    "PUT " + P + "/services {\"services\":[],\"setup\":[]}")),
            Map.entry("POST /api/v1/projects/{sharedProjectId}/services/import-compose", foreign("POST " + P + "/services/import-compose")),
            Map.entry("GET /api/v1/projects/{sharedProjectId}/toolchains", foreign("GET " + P + "/toolchains")),
            Map.entry("GET /api/v1/projects/{sharedProjectId}/tests", foreign("GET " + P + "/tests")),
            Map.entry("PUT /api/v1/projects/{sharedProjectId}/tests", foreign("PUT " + P + "/tests {\"commands\":[\"true\"]}")),
            Map.entry("PUT /api/v1/projects/{sharedProjectId}/tests/gate-mode", foreign(
                    "PUT " + P + "/tests/gate-mode {\"mode\":\"OFF\"}")),
            Map.entry("POST /api/v1/workspaces/{workspaceId}/test-runs", foreign("POST " + W + "/test-runs")),
            Map.entry("GET /api/v1/workspaces/{workspaceId}/test-runs", foreign("GET " + W + "/test-runs")),
            Map.entry("GET /api/v1/workspaces/{workspaceId}/test-runs/{runId}", foreign(
                    "GET " + W + "/test-runs/{X}", "GET /api/v1/workspaces/{aW}/test-runs/{X}")),
            Map.entry("PUT /api/v1/projects/{sharedProjectId}/toolchains", foreign(
                    "PUT " + P + "/toolchains {\"toolchains\":[],\"tauriImageEnabled\":false}")),
            // ---------- workspaces ----------
            Map.entry("POST /api/v1/workspaces", foreign("POST /api/v1/workspaces {\"sharedProjectId\":{P}}")),
            Map.entry("GET /api/v1/workspaces/{workspaceId}", foreign("GET " + W)),
            Map.entry("GET /api/v1/workspaces/{workspaceId}/anti-leak-policy", foreign("GET " + W + "/anti-leak-policy")),
            Map.entry("POST /api/v1/workspaces/{workspaceId}/security-events", foreign(
                    "POST " + W + "/security-events {\"type\":\"COPY_BLOCKED\",\"count\":1}")),
            Map.entry("GET /api/v1/workspaces/{workspaceId}/files", foreign("GET " + W + "/files?path=src")),
            Map.entry("DELETE /api/v1/workspaces/{workspaceId}/files", foreign("DELETE " + W + "/files?path=src/App.java")),
            Map.entry("POST /api/v1/workspaces/{workspaceId}/files/folders", foreign("POST " + W + "/files/folders?path=src/x")),
            Map.entry("POST /api/v1/workspaces/{workspaceId}/files/rename", foreign(
                    "POST " + W + "/files/rename?from=src/App.java&to=src/B.java")),
            Map.entry("GET /api/v1/workspaces/{workspaceId}/files/content", foreign("GET " + W + "/files/content?path=src/App.java")),
            Map.entry("POST /api/v1/workspaces/{workspaceId}/files/content", foreign(
                    "POST " + W + "/files/content?path=src/New.java {\"content\":\"x\"}")),
            Map.entry("PUT /api/v1/workspaces/{workspaceId}/files/content", foreign(
                    "PUT " + W + "/files/content?path=src/App.java {\"content\":\"x\",\"expectedVersion\":null}")),
            Map.entry("GET /api/v1/workspaces/{workspaceId}/changes", foreign("GET " + W + "/changes")),
            Map.entry("POST /api/v1/workspaces/{workspaceId}/changes/discard", foreign(
                    "POST " + W + "/changes/discard {\"paths\":[\"src/App.java\"]}")),
            Map.entry("GET /api/v1/workspaces/{workspaceId}/diff", foreign("GET " + W + "/diff?path=src/App.java")),
            Map.entry("POST /api/v1/workspaces/{workspaceId}/branches", foreign("POST " + W + "/branches {\"name\":\"x-branch\"}")),
            Map.entry("POST /api/v1/workspaces/{workspaceId}/commits", foreign(
                    "POST " + W + "/commits {\"message\":\"m\",\"paths\":[\"src/App.java\"]}")),
            Map.entry("POST /api/v1/workspaces/{workspaceId}/push", foreign("POST " + W + "/push {}")),
            Map.entry("POST /api/v1/workspaces/{workspaceId}/pull-requests", foreign(
                    "POST " + W + "/pull-requests {\"title\":\"t\",\"body\":\"b\",\"branchName\":\"x\",\"baseBranchName\":\"main\"}")),
            Map.entry("GET /api/v1/workspaces/{workspaceId}/sync-status", foreign("GET " + W + "/sync-status")),
            Map.entry("POST /api/v1/workspaces/{workspaceId}/update-from-default-branch", foreign("POST " + W + "/update-from-default-branch")),
            Map.entry("GET /api/v1/workspaces/{workspaceId}/previews", foreign("GET " + W + "/previews")),
            Map.entry("POST /api/v1/workspaces/{workspaceId}/previews", foreign("POST " + W + "/previews {\"port\":5173}")),
            Map.entry("DELETE /api/v1/workspaces/{workspaceId}/previews/{port}", foreign("DELETE " + W + "/previews/5173")),
            Map.entry("GET /api/v1/workspaces/{workspaceId}/services-status", foreign("GET " + W + "/services-status")),
            Map.entry("GET /api/v1/workspaces/{workspaceId}/setup-log", foreign("GET " + W + "/setup-log")),
            Map.entry("POST /api/v1/workspaces/{workspaceId}/setup-runs", foreign("POST " + W + "/setup-runs")),
            Map.entry("POST /api/v1/workspaces/{workspaceId}/terminal-sessions", foreign("POST " + W + "/terminal-sessions")),
            Map.entry("GET /api/v1/workspaces/{workspaceId}/view-state", foreign("GET " + W + "/view-state")),
            Map.entry("PUT /api/v1/workspaces/{workspaceId}/view-state", foreign(
                    "PUT " + W + "/view-state {\"tabs\":[],\"activePath\":null,\"panel\":null}")),
            // ---------- people, roles, invites ----------
            Map.entry("GET /api/v1/members", new Own("GET /api/v1/members")),
            Map.entry("PUT /api/v1/members/{userAccountId}/role", foreign(
                    "PUT /api/v1/members/{U}/role {\"role\":\"VIEWER\"}",
                    "PUT /api/v1/members/{aU}/role {\"customRoleId\":{R}}")),
            Map.entry("DELETE /api/v1/members/{userAccountId}", foreign("DELETE /api/v1/members/{U}")),
            Map.entry("GET /api/v1/roles", new Own("GET /api/v1/roles")),
            Map.entry("POST /api/v1/roles", new Own("POST /api/v1/roles {\"name\":\"a-role\",\"permissions\":[\"audit.view\"]}")),
            Map.entry("PUT /api/v1/roles/{customRoleId}", foreign(
                    "PUT /api/v1/roles/{R} {\"name\":\"taken-over\",\"permissions\":[\"audit.view\"]}")),
            Map.entry("DELETE /api/v1/roles/{customRoleId}", foreign("DELETE /api/v1/roles/{R}")),
            Map.entry("GET /api/v1/invites", new Own("GET /api/v1/invites")),
            Map.entry("POST /api/v1/invites", foreign(
                    "POST /api/v1/invites {\"email\":\"x-{T}@example.com\",\"customRoleId\":{R},\"projects\":[]}",
                    "POST /api/v1/invites {\"email\":\"y-{T}@example.com\",\"role\":\"DEVELOPER\",\"projects\":"
                            + "[{\"projectId\":{P},\"access\":\"FOLDER\",\"folder\":\"src\"}]}")),
            Map.entry("POST /api/v1/invites/{inviteId}/resend", foreign("POST /api/v1/invites/{I}/resend")),
            Map.entry("DELETE /api/v1/invites/{inviteId}", foreign("DELETE /api/v1/invites/{I}")),
            Map.entry("POST /api/v1/invites/lookup", new Open("InviteApiTest (token only; unknown and foreign look the same)")),
            Map.entry("POST /api/v1/invites/accept", new Open("InviteApiTest")),
            // ---------- me ----------
            Map.entry("GET /api/v1/me", new Own("GET /api/v1/me")),
            Map.entry("GET /api/v1/users/me", new Own("GET /api/v1/users/me")),
            Map.entry("GET /api/v1/me/alerts", new Own("GET /api/v1/me/alerts")),
            Map.entry("GET /api/v1/me/alerts/unread-count", new Own("GET /api/v1/me/alerts/unread-count")),
            Map.entry("POST /api/v1/me/alerts/{alertId}/read", foreign("POST /api/v1/me/alerts/{L}/read")),
            Map.entry("POST /api/v1/me/alerts/read-all", new Own("POST /api/v1/me/alerts/read-all")),
            Map.entry("GET /api/v1/me/notifications", new Own("GET /api/v1/me/notifications")),
            Map.entry("GET /api/v1/me/notifications/unread-count", new Own("GET /api/v1/me/notifications/unread-count")),
            Map.entry("POST /api/v1/me/notifications/read", new Own("POST /api/v1/me/notifications/read {\"upToId\":{N}}")),
            Map.entry("GET /api/v1/me/editor-settings", new Own("GET /api/v1/me/editor-settings")),
            Map.entry("PUT /api/v1/me/editor-settings", new Own("PUT /api/v1/me/editor-settings {\"autosave\":true}")),
            Map.entry("GET /api/v1/me/profile", new Own("GET /api/v1/me/profile")),
            Map.entry("PUT /api/v1/me/profile", new Own("PUT /api/v1/me/profile {\"displayName\":\"Owner of A\"}")),
            Map.entry("POST /api/v1/me/password", new Own("POST /api/v1/me/password {\"currentPassword\":\"wrong guess\",\"newPassword\":\"another long unusual passphrase\"}")),
            Map.entry("POST /api/v1/me/recovery-codes", new Own("POST /api/v1/me/recovery-codes {\"code\":\"000000\"}")),
            Map.entry("POST /api/v1/me/github-link", new Own("POST /api/v1/me/github-link")),
            Map.entry("POST /api/v1/me/github-unlink", new Own("POST /api/v1/me/github-unlink {\"code\":\"000000\"}")),
            Map.entry("GET /api/v1/me/sessions", new Own("GET /api/v1/me/sessions")),
            Map.entry("DELETE /api/v1/me/sessions/{sessionId}", foreign("DELETE /api/v1/me/sessions/{S}")),
            Map.entry("POST /api/v1/me/sessions/end-others", new Own("POST /api/v1/me/sessions/end-others")),
            // ---------- company, home, settings, onboarding ----------
            Map.entry("GET /api/v1/home", new Own("GET /api/v1/home")),
            Map.entry("GET /api/v1/home/activity", new Own("GET /api/v1/home/activity?scope=TEAM")),
            Map.entry("GET /api/v1/company", new Own("GET /api/v1/company")),
            Map.entry("PUT /api/v1/company", new Own("PUT /api/v1/company {\"name\":\"Company A\",\"businessType\":\"SOFTWARE_AGENCY\","
                    + "\"country\":\"IN\",\"timeZone\":\"Asia/Kolkata\",\"teamSize\":\"6-20\"}")),
            Map.entry("GET /api/v1/settings/github", new Own("GET /api/v1/settings/github")),
            Map.entry("GET /api/v1/settings/github/repositories", new Own("GET /api/v1/settings/github/repositories")),
            Map.entry("POST /api/v1/settings/github/check", new Own("POST /api/v1/settings/github/check")),
            Map.entry("GET /api/v1/onboarding/github/connect", new Own("GET /api/v1/onboarding/github/connect")),
            Map.entry("POST /api/v1/onboarding/github/connect", new Own("POST /api/v1/onboarding/github/connect")),
            Map.entry("DELETE /api/v1/onboarding/github/connect", new Own("DELETE /api/v1/onboarding/github/connect")),
            Map.entry("POST /api/v1/onboarding/github/connect/installations/{installationId}", new ForeignInBody(
                    "POST /api/v1/onboarding/github/connect/installations/{T}")),
            Map.entry("POST /api/v1/onboarding/invite/skip", new Own("POST /api/v1/onboarding/invite/skip")),
            Map.entry("GET /api/v1/onboarding/repositories", new Own("GET /api/v1/onboarding/repositories")),
            Map.entry("POST /api/v1/onboarding/repositories", new ForeignInBody(
                    "POST /api/v1/onboarding/repositories {\"repositories\":[{\"owner\":\"{RO}\",\"name\":\"{RN}\"}]}")),
            // ---------- not signed-in ----------
            Map.entry("GET /api/v1/auth/csrf", new Open("CsrfAndCorsApiTest")),
            Map.entry("POST /api/v1/auth/login", new Open("SignUpAndSignInApiTest, CompanyEnumerationApiTest")),
            Map.entry("POST /api/v1/auth/login/mfa", new Open("SignUpAndSignInApiTest")),
            Map.entry("POST /api/v1/auth/login/email-code", new Open("SignUpAndSignInApiTest")),
            Map.entry("POST /api/v1/auth/login/enrolment-code", new Open("SignUpAndSignInApiTest")),
            Map.entry("POST /api/v1/auth/logout", new Open("SignUpAndSignInApiTest")),
            Map.entry("POST /api/v1/auth/password/forgot", new Open("CompanyEnumerationApiTest")),
            Map.entry("POST /api/v1/auth/password/reset", new Open("SignUpAndSignInApiTest")),
            Map.entry("POST /api/v1/auth/signup", new Open("CompanyEnumerationApiTest")),
            Map.entry("POST /api/v1/auth/verify-email", new Open("SignUpAndSignInApiTest")),
            Map.entry("POST /api/v1/auth/verify-email/resend", new Open("SignUpAndSignInApiTest")),
            Map.entry("POST /api/v1/auth/totp/enrol", new Open("SignUpAndSignInApiTest")),
            Map.entry("POST /api/v1/auth/totp/confirm", new Open("SignUpAndSignInApiTest")),
            Map.entry("POST /api/v1/companies", new Open("SignUpAndSignInApiTest")),
            Map.entry("GET /api/v1/companies/slug-availability", new Open("CompanyEnumerationApiTest")),
            Map.entry("GET /api/v1/github/connect", new Open("LegacyGithubSignInFlowApiTest")),
            Map.entry("GET /api/v1/github/callback", new Open("LegacyGithubSignInFlowApiTest")),
            Map.entry("POST /api/v1/github/webhooks", new Open("CompanySeparationTest (webhooks for B never touch A)")),
            Map.entry("ANY /error", new Open("Spring Boot error page"))));

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TestTenants testTenants;
    @Autowired private SharedProjectRepository sharedProjectRepository;
    @Autowired private ProjectMemberRepository projectMemberRepository;
    @Autowired private WorkspaceRepository workspaceRepository;
    @Autowired private UserSessionService userSessionService;
    @Autowired private AlertService alertService;
    @Autowired private AuditService auditService;
    @Autowired private CompanyContext companyContext;
    @Autowired @Qualifier("requestMappingHandlerMapping") private RequestMappingHandlerMapping handlerMapping;

    @MockitoBean private GithubAppClient githubAppClient;
    @MockitoBean private GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;

    private TwoCompanyFixture fixture;
    private CompanyWorld companyA;
    private CompanyWorld companyB;

    @BeforeEach
    void twoCompanies() throws Exception {
        fixture = new TwoCompanyFixture(mockMvc, jdbcTemplate, testTenants, sharedProjectRepository,
                projectMemberRepository, workspaceRepository, userSessionService, alertService, auditService,
                companyContext, ROOT);
        companyA = fixture.build("a", "acme", "payflow");
        companyB = fixture.build("b", "beta", "ledger");
        // "GitHub" answers for B's repository with B's installation, and knows no other repository.
        when(githubAppClient.findRepositoryInstallationId(anyString(), anyString())).thenReturn(Optional.empty());
        when(githubAppClient.findRepositoryInstallationId(eq("beta"), eq("ledger")))
                .thenReturn(Optional.of(companyB.installationId()));
        when(githubAppClient.getRepositoryDefaultBranch(anyString(), anyString(), any())).thenReturn("main");
        when(githubAppInstallationTokenProvider.getRepositoryAccessToken(any(), anyString())).thenReturn("test-token");
    }

    @Test
    void everyEndpointIsInTheMatrix() {
        TreeSet<String> endpoints = new TreeSet<>();
        for (RequestMappingInfo mapping : handlerMapping.getHandlerMethods().keySet()) {
            for (String pattern : mapping.getPatternValues()) {
                if (mapping.getMethodsCondition().getMethods().isEmpty()) {
                    endpoints.add("ANY " + pattern);
                }
                mapping.getMethodsCondition().getMethods().forEach(method -> endpoints.add(method + " " + pattern));
            }
        }
        TreeSet<String> missing = new TreeSet<>(endpoints);
        missing.removeAll(MATRIX.keySet());
        assertTrue(missing.isEmpty(), "endpoints not in the O5 isolation matrix (add a probe): " + missing);
        TreeSet<String> stale = new TreeSet<>(MATRIX.keySet());
        stale.removeAll(endpoints);
        assertTrue(stale.isEmpty(), "matrix entries for endpoints that no longer exist: " + stale);
    }

    @Test
    void companyAsSessionNeverReachesCompanyBsRecords() throws Exception {
        // Positive control: B's own owner reaches the same records, so the ids are real.
        for (String own : List.of("GET " + P, "GET " + W, "GET " + W + "/files/content?path=src/App.java",
                "GET " + P + "/anti-leak-settings")) {
            assertEquals(200, call(companyB.ownerSession(), own, companyB).getStatus(), own + " as B's owner");
        }

        Map<String, Integer> companyBRowsBefore = fixture.rowCounts(companyB.companyId());
        List<String> failures = new ArrayList<>();
        MockHttpSession sessionOfA = companyA.ownerSession();
        for (Map.Entry<String, Probe> entry : MATRIX.entrySet()) {
            switch (entry.getValue()) {
                case Foreign foreign -> {
                    for (String template : foreign.requests()) {
                        MockHttpServletResponse onB = call(sessionOfA, template, companyB);
                        MockHttpServletResponse onMissing = call(sessionOfA, template, null);
                        if (onB.getStatus() != 404) {
                            failures.add(template + " -> " + onB.getStatus() + " " + messageOf(onB));
                        } else if (onMissing.getStatus() != 404 || !messageOf(onB).equals(messageOf(onMissing))) {
                            failures.add(template + " hints: B's id -> 404 \"" + messageOf(onB) + "\", missing id -> "
                                    + onMissing.getStatus() + " \"" + messageOf(onMissing) + "\"");
                        }
                    }
                }
                case ForeignInBody inBody -> {
                    MockHttpServletResponse onB = call(sessionOfA, inBody.request(), companyB);
                    MockHttpServletResponse onMissing = call(sessionOfA, inBody.request(), null);
                    if (onB.getStatus() < 400 || onB.getStatus() >= 500 || onB.getStatus() != onMissing.getStatus()
                            || !messageOf(onB).equals(messageOf(onMissing))) {
                        failures.add(inBody.request() + " hints: B's -> " + onB.getStatus() + " \"" + messageOf(onB)
                                + "\", missing -> " + onMissing.getStatus() + " \"" + messageOf(onMissing) + "\"");
                    }
                }
                case Own own -> {
                    MockHttpServletResponse response = call(sessionOfA, own.request(), companyB);
                    String body = response.getContentAsString();
                    boolean read = own.request().startsWith("GET ");
                    if (response.getStatus() >= 500 || (read && response.getStatus() != 200)) {
                        failures.add(own.request() + " -> " + response.getStatus());
                    }
                    companyB.markers().stream().filter(body::contains)
                            .forEach(marker -> failures.add(own.request() + " shows B's \"" + marker + "\""));
                }
                case Open open -> assertFalse(open.coveredBy().isBlank());
            }
        }
        assertTrue(failures.isEmpty(), "cross-company answers:\n" + String.join("\n", failures));

        assertEquals(companyBRowsBefore, fixture.rowCounts(companyB.companyId()), () -> "B's rows are untouched; B's audit: "
                + jdbcTemplate.queryForList("SELECT CONCAT(audit_event_type, ' by ', COALESCE(actor_user_account_id, 0)) FROM "
                + "audit_events WHERE company_id = ? ORDER BY audit_event_id", String.class, companyB.companyId())
                + "; A's owner is " + companyA.owner().getUserAccountId());
        assertEquals(List.of("WARN"), jdbcTemplate.queryForList("SELECT gate_mode FROM project_test_settings WHERE "
                + "company_id = ?", String.class, companyB.companyId()), "B's gate mode");
        assertEquals(List.of("7 77 TRUE"), jdbcTemplate.queryForList("SELECT CONCAT(copy_line_limit, ' ', bulk_read_threshold, "
                + "' ', CASE WHEN watermark_enabled THEN 'TRUE' ELSE 'FALSE' END) FROM project_anti_leak_settings WHERE "
                + "company_id = ?", String.class, companyB.companyId()));
        assertEquals("role-" + companyB.tag(), jdbcTemplate.queryForObject("SELECT role_name FROM company_roles WHERE "
                + "company_role_id = ?", String.class, companyB.customRoleId()));
        assertEquals("DEVELOPER", jdbcTemplate.queryForObject("SELECT company_role FROM user_accounts WHERE user_account_id = ?",
                String.class, companyB.developer().getUserAccountId()));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_sessions WHERE company_id = ? AND "
                + "revoked_at IS NOT NULL", Integer.class, companyB.companyId()), "no session of B was ended");
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_alerts WHERE company_id = ? AND read_at IS NOT NULL",
                Integer.class, companyB.companyId()), "no alert of B was marked read");
    }

    /** "METHOD path?query {json}" with the placeholders filled from {@code target} (null = ids that do not exist). */
    private MockHttpServletResponse call(MockHttpSession session, String template, CompanyWorld target) throws Exception {
        String filled = fill(template, target);
        int space = filled.indexOf(' ');
        int bodyStart = filled.indexOf(" {");
        String method = filled.substring(0, space);
        String url = bodyStart < 0 ? filled.substring(space + 1) : filled.substring(space + 1, bodyStart);
        var request = MockMvcRequestBuilders.request(HttpMethod.valueOf(method), url).session(session);
        if (bodyStart >= 0) {
            request.contentType(MediaType.APPLICATION_JSON).content(filled.substring(bodyStart + 1));
        }
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private String fill(String template, CompanyWorld target) {
        boolean missing = target == null;
        return template
                .replace("{aP}", companyA.project().getSharedProjectId().toString())
                .replace("{aU}", companyA.developer().getUserAccountId().toString())
                .replace("{aW}", companyA.workspaceId())
                .replace("{X}", missing ? MISSING_NUMBER : target.testRunId().toString())
                .replace("{RO}", missing ? "nobody" : target.project().getGithubRepoOwner())
                .replace("{RN}", missing ? "nothing" : target.project().getGithubRepoName())
                .replace("{P}", missing ? MISSING_NUMBER : target.project().getSharedProjectId().toString())
                .replace("{W}", missing ? "ws-missing0000" : target.workspaceId())
                .replace("{M}", missing ? MISSING_NUMBER : target.developerProjectMemberId().toString())
                .replace("{N}", missing ? MISSING_NUMBER : target.announcementId().toString())
                .replace("{U}", missing ? MISSING_NUMBER : target.developer().getUserAccountId().toString())
                .replace("{R}", missing ? MISSING_NUMBER : target.customRoleId().toString())
                .replace("{I}", missing ? MISSING_NUMBER : target.inviteId().toString())
                .replace("{S}", missing ? "00000000-0000-0000-0000-000000000000" : target.developerSessionId())
                .replace("{L}", missing ? MISSING_NUMBER : target.alertId().toString())
                .replace("{T}", missing ? MISSING_NUMBER : target.installationId().toString());
    }

    private static String messageOf(MockHttpServletResponse response) throws Exception {
        String body = response.getContentAsString();
        try {
            return String.valueOf((Object) JsonPath.read(body, "$.message"));
        } catch (RuntimeException notJson) {
            return body;
        }
    }
}
