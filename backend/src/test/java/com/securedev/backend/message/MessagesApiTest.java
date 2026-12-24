package com.securedev.backend.message;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.auth.SignInMethod;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.company.TestTenants;
import com.securedev.backend.project.ProjectMember;
import com.securedev.backend.project.ProjectMemberRepository;
import com.securedev.backend.project.ProjectMemberRole;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.UserAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Feature M through the API with real sessions: who may send which level to whom (built-in and custom roles), the
 * rank rule and its daily limit, rate limits, mutes, broadcasts, unread counts, stable keyset pages, metadata-only
 * audit and custom-role ranks.
 */
@SpringBootTest
@AutoConfigureMockMvc
class MessagesApiTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private TestTenants testTenants;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserSessionService userSessionService;
    @Autowired private SharedProjectRepository sharedProjectRepository;
    @Autowired private ProjectMemberRepository projectMemberRepository;

    private Long companyId;
    private UserAccount owner;
    private UserAccount admin;
    private UserAccount developer;
    private UserAccount viewer;
    /** Custom role "Lead": messages.important, ranked like a DEVELOPER. */
    private UserAccount lead;
    /** Custom role "Observer": no permissions, ranked like a VIEWER. */
    private UserAccount observer;
    /** In payflow: owner, developer, viewer, lead. Observer is in no project. */
    private SharedProject payflow;
    private final Map<Long, MockHttpSession> sessions = new HashMap<>();

    @BeforeEach
    void company() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        companyId = testTenants.newCompanyId();
        testTenants.linkGithubInstallation(companyId, ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE));
        owner = person("OWNER", null, "Olive Owner");
        admin = person("ADMIN", null, "Ada Admin");
        developer = person("DEVELOPER", null, "Dev Eloper");
        viewer = person("VIEWER", null, "Vi Ewer");
        lead = person("CUSTOM", customRole("Lead " + suffix, "DEVELOPER", "messages.important"), "Lee Lead");
        observer = person("CUSTOM", customRole("Observer " + suffix, "VIEWER", null), "Obi Observer");
        payflow = sharedProjectRepository.save(new SharedProject("acme-" + suffix, "payflow", "main", owner));
        projectMemberRepository.save(new ProjectMember(payflow, owner, ProjectMemberRole.OWNER, null, owner));
        for (UserAccount member : List.of(developer, viewer, lead)) {
            projectMemberRepository.save(new ProjectMember(payflow, member, ProjectMemberRole.MEMBER, null, owner));
        }
    }

    @Test
    void whoMaySendWhichLevelToWhom() throws Exception {
        String project = "\"audience\":\"PROJECT\",\"projectId\":" + payflow.getSharedProjectId();
        String company = "\"audience\":\"COMPANY\"";
        // CRITICAL: only the owner's company-wide incident broadcast.
        assertEquals(201, send(owner, "CRITICAL", company));
        assertEquals(403, send(admin, "CRITICAL", company));
        assertEquals(403, send(owner, "CRITICAL", project));
        assertEquals(403, send(owner, "CRITICAL", users(admin)));
        // Company-wide: messages.broadcast (owner, admin); IMPORTANT also needs messages.important.
        assertEquals(201, send(admin, "IMPORTANT", company));
        assertEquals(403, send(developer, "INFO", company));
        assertEquals(403, send(lead, "IMPORTANT", company), "important but no broadcast");
        // Project channel: any member for INFO; IMPORTANT with messages.important; non-members do not see it (404).
        assertEquals(201, send(viewer, "INFO", project));
        assertEquals(403, send(developer, "IMPORTANT", project));
        assertEquals(201, send(lead, "IMPORTANT", project), "a custom role with messages.important");
        assertEquals(404, send(observer, "INFO", project));
        // Direct IMPORTANT: only to people in the sender's scope (a shared project), never upwards.
        assertEquals(201, send(lead, "IMPORTANT", users(viewer)), "shares payflow, ranked below");
        assertEquals(403, send(lead, "IMPORTANT", users(observer)), "no shared project, no broadcast");
        assertEquals(403, send(lead, "IMPORTANT", users(owner)), "higher rank: INFO only");
        assertEquals(201, send(admin, "IMPORTANT", users(observer)), "broadcast scope: everyone");
        assertEquals(403, send(developer, "IMPORTANT", users(viewer)));
        // Unknown or own ids are 404 / 400, an empty subject 400.
        assertEquals(404, status(post("/api/v1/messages"), developer, "{\"level\":\"INFO\",\"audience\":\"USERS\","
                + "\"userIds\":[987654321],\"subject\":\"s\"}"));
        assertEquals(400, status(post("/api/v1/messages"), developer, "{\"level\":\"INFO\",\"audience\":\"USERS\","
                + "\"userIds\":[" + viewer.getUserAccountId() + "],\"subject\":\" \"}"));
    }

    @Test
    void aLowerRankSendsAHigherRankThreeInfoADayUntilAnswered() throws Exception {
        for (int message = 0; message < 3; message++) {
            assertEquals(201, send(observer, "INFO", users(admin)));
        }
        assertEquals(429, send(observer, "INFO", users(admin)), "no spamming a higher role");
        assertEquals(201, send(viewer, "INFO", users(observer)), "same rank: no daily limit");
        assertEquals(201, send(admin, "INFO", users(viewer)), "downwards: no daily limit");
        // The admin answers: from now on a normal conversation (still INFO only upwards).
        Long received = ((Number) JsonPath.read(read(admin, "/api/v1/messages/inbox"), "$.items[0].messageId")).longValue();
        assertEquals(201, status(post("/api/v1/messages"), admin, "{\"level\":\"INFO\",\"subject\":\"Re\",\"replyToMessageId\":"
                + received + "}"));
        assertEquals(201, send(observer, "INFO", users(admin)));
        assertEquals(403, send(observer, "IMPORTANT", users(admin)));
        assertEquals(List.of("s", "Re", "s", "s", "s"), JsonPath.read(read(observer, // newest first
                "/api/v1/messages/conversations/" + admin.getUserAccountId()), "$.items[*].subject"));
        String options = read(observer, "/api/v1/messages/compose-options");
        assertEquals(List.of(), JsonPath.read(options, "$.companyLevels"));
        assertEquals(List.of(true), JsonPath.read(options, "$.recipients[?(@.userId == " + owner.getUserAccountId() + ")].higherRank"));
        assertEquals(List.of(3), JsonPath.read(options, "$.recipients[?(@.userId == " + owner.getUserAccountId() + ")].remainingToday"));
        assertEquals(List.of(List.of("INFO")), JsonPath.read(options, "$.recipients[?(@.userId == " + viewer.getUserAccountId() + ")].levels"));
    }

    @Test
    void everyoneHasAnHourlyLimit() throws Exception {
        for (int message = 0; message < MessageServiceImpl.SENT_PER_HOUR; message++) {
            assertEquals(201, send(developer, "INFO", users(viewer)));
        }
        assertEquals(429, send(developer, "INFO", users(viewer)));
    }

    @Test
    void mutesHoldExceptForCriticalAndOwnerBroadcasts() throws Exception {
        assertEquals(200, status(put("/api/v1/messages/mutes/project/" + payflow.getSharedProjectId()), developer, null));
        assertEquals(200, status(put("/api/v1/messages/mutes/sender/" + admin.getUserAccountId()), developer, null));
        assertEquals(List.of(payflow.getSharedProjectId().intValue()), JsonPath.read(read(developer, "/api/v1/messages/mutes"),
                "$.projectIds"));
        assertEquals(201, send(viewer, "INFO", "\"audience\":\"PROJECT\",\"projectId\":" + payflow.getSharedProjectId()));
        assertEquals(201, send(admin, "IMPORTANT", users(developer)));
        assertEquals(201, send(admin, "INFO", "\"audience\":\"COMPANY\""));
        assertEquals(0, unread(developer, "all"), "muted channel, muted sender, admin broadcast");
        assertEquals(201, send(owner, "INFO", "\"audience\":\"COMPANY\""));
        assertEquals(201, send(owner, "CRITICAL", "\"audience\":\"COMPANY\""));
        assertEquals(2, unread(developer, "all"), "an owner broadcast and CRITICAL always arrive");
        assertEquals(1, unread(developer, "critical"));
        assertEquals(200, status(delete("/api/v1/messages/mutes/project/" + payflow.getSharedProjectId()), developer, null));
        assertEquals(201, send(viewer, "INFO", "\"audience\":\"PROJECT\",\"projectId\":" + payflow.getSharedProjectId()));
        assertEquals(3, unread(developer, "all"));
        // Muting someone else's project or a stranger is not possible.
        assertEquals(404, status(put("/api/v1/messages/mutes/project/987654321"), developer, null));
        assertEquals(404, status(put("/api/v1/messages/mutes/sender/987654321"), developer, null));
    }

    @Test
    void broadcastsReachEveryoneElseAndCountsFollowTheTabs() throws Exception {
        assertEquals(201, send(owner, "CRITICAL", "\"audience\":\"COMPANY\""));
        assertEquals(201, send(admin, "IMPORTANT", "\"audience\":\"COMPANY\""));
        for (UserAccount member : List.of(developer, viewer, lead, observer)) {
            assertEquals(2, unread(member, "all"));
            assertEquals(1, unread(member, "critical"));
            assertEquals(1, unread(member, "important"));
        }
        assertEquals(1, unread(owner, "all"), "never to oneself");
        String tab = read(viewer, "/api/v1/messages/inbox?tab=IMPORTANT");
        assertEquals(List.of("IMPORTANT"), JsonPath.read(tab, "$.items[*].level"));
        assertEquals(List.of("Ada Admin"), JsonPath.read(tab, "$.items[*].sender.name"));
        assertEquals(200, status(post("/api/v1/messages/inbox/read?tab=CRITICAL"), viewer, null));
        assertEquals(1, unread(viewer, "all"));
        assertEquals(0, unread(viewer, "critical"));
        // Sent lists the sender's own messages only.
        assertEquals(List.of("IMPORTANT"), JsonPath.read(read(admin, "/api/v1/messages/sent"), "$.items[*].level"));
    }

    @Test
    void pagesAreStableWhileNewMessagesArrive() throws Exception {
        for (int message = 0; message < 23; message++) {
            assertEquals(201, send(owner, "INFO", users(developer)));
        }
        List<Long> seen = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            String page = read(developer, "/api/v1/messages/inbox?size=10" + (cursor == null ? "" : "&cursor=" + cursor));
            List<Integer> ids = JsonPath.read(page, "$.items[*].itemId");
            ids.forEach(id -> seen.add(id.longValue()));
            cursor = JsonPath.read(page, "$.nextCursor");
            assertEquals(201, send(admin, "INFO", users(developer)), "a new message between two pages");
            pages++;
        } while (cursor != null);
        assertEquals(3, pages);
        assertEquals(23, seen.size(), "the 23 from before the first page, none twice, none skipped");
        assertEquals(seen.size(), new LinkedHashSet<>(seen).size());
        List<Long> sorted = new ArrayList<>(seen);
        sorted.sort((a, b) -> Long.compare(b, a));
        assertEquals(sorted, seen, "newest first");
        assertEquals(26, ((List<?>) JsonPath.read(read(developer, "/api/v1/messages/inbox?size=500"), "$.items")).size());
        assertEquals(50, MessageServiceImpl.pageSize(500), "never more than 50 per page");
        assertEquals(10, MessageServiceImpl.pageSize(null), "the first 10 by default");
        assertEquals(400, status(get("/api/v1/messages/inbox?cursor=abc"), developer, null));
    }

    @Test
    void theProjectChannelAndTheAuditHoldNoTextBeyondTheMessage() throws Exception {
        assertEquals(201, status(post("/api/v1/messages"), viewer, "{\"level\":\"INFO\",\"audience\":\"PROJECT\",\"projectId\":"
                + payflow.getSharedProjectId() + ",\"subject\":\"Deploy plan\",\"body\":\"secret-plan-text\"}"));
        String channel = read(lead, "/api/v1/projects/" + payflow.getSharedProjectId() + "/channel");
        assertEquals(List.of("Deploy plan"), JsonPath.read(channel, "$.items[*].subject"));
        assertEquals(List.of(com.securedev.backend.antileak.ProjectAntiLeakSettings.DEFAULT_COPY_LINE_LIMIT),
                JsonPath.read(channel, "$.items[*].copyLineLimit"), "the project's copy limit (default)");
        assertEquals(404, status(get("/api/v1/projects/" + payflow.getSharedProjectId() + "/channel"), observer, null));
        List<String> audit = jdbcTemplate.queryForList("SELECT audit_target_description FROM audit_events "
                + "WHERE company_id = ? AND audit_event_type = 'MESSAGE_SENT'", String.class, companyId);
        assertEquals(List.of("level=INFO audience=PROJECT recipients=3 muted=0"), audit);
        assertTrue(audit.stream().noneMatch(target -> target.contains("Deploy") || target.contains("secret")));
    }

    @Test
    void customRolesGetARankNeverAboveTheirCreatorsOwn() throws Exception {
        MvcResult created = mockMvc.perform(with(post("/api/v1/roles"), admin, "{\"name\":\"Tech lead\","
                + "\"permissions\":[\"messages.important\"],\"rank\":\"ADMIN\"}")).andReturn();
        assertEquals(201, created.getResponse().getStatus());
        assertEquals("ADMIN", JsonPath.read(created.getResponse().getContentAsString(), "$.rank"));
        assertEquals(400, mockMvc.perform(with(post("/api/v1/roles"), admin, "{\"name\":\"Boss\",\"permissions\":[],"
                + "\"rank\":\"OWNER\"}")).andReturn().getResponse().getStatus());
        MvcResult defaulted = mockMvc.perform(with(post("/api/v1/roles"), owner, "{\"name\":\"Helper\",\"permissions\":[]}"))
                .andReturn();
        assertEquals("DEVELOPER", JsonPath.read(defaulted.getResponse().getContentAsString(), "$.rank"));
        // A DEVELOPER-ranked role manager cannot create an ADMIN-ranked role.
        Long manager = customRole("Role manager " + UUID.randomUUID().toString().substring(0, 6), "DEVELOPER", "roles.manage");
        UserAccount roleManager = person("CUSTOM", manager, "Rob Manager");
        assertEquals(403, mockMvc.perform(with(post("/api/v1/roles"), roleManager, "{\"name\":\"Up\",\"permissions\":[],"
                + "\"rank\":\"ADMIN\"}")).andReturn().getResponse().getStatus());
    }

    // ---------- helpers ----------

    private int send(UserAccount sender, String level, String audienceJson) throws Exception {
        return status(post("/api/v1/messages"), sender, "{\"level\":\"" + level + "\"," + audienceJson + ",\"subject\":\"s\"}");
    }

    private static String users(UserAccount... recipients) {
        List<String> ids = new ArrayList<>();
        for (UserAccount recipient : recipients) {
            ids.add(String.valueOf(recipient.getUserAccountId()));
        }
        return "\"audience\":\"USERS\",\"userIds\":[" + String.join(",", ids) + "]";
    }

    private long unread(UserAccount user, String tab) throws Exception {
        return ((Number) JsonPath.read(read(user, "/api/v1/messages/unread-counts"), "$." + tab)).longValue();
    }

    private String read(UserAccount user, String path) throws Exception {
        MvcResult result = mockMvc.perform(with(get(path), user, null)).andReturn();
        assertEquals(200, result.getResponse().getStatus(), result.getResponse().getContentAsString());
        return result.getResponse().getContentAsString();
    }

    private int status(MockHttpServletRequestBuilder request, UserAccount user, String json) throws Exception {
        return mockMvc.perform(with(request, user, json)).andReturn().getResponse().getStatus();
    }

    private MockHttpServletRequestBuilder with(MockHttpServletRequestBuilder request, UserAccount user, String json) {
        request.session(sessions.computeIfAbsent(user.getUserAccountId(), id -> {
            MockHttpServletRequest signIn = new MockHttpServletRequest();
            userSessionService.start(user, SignInMethod.PASSWORD, signIn);
            return (MockHttpSession) signIn.getSession(false);
        }));
        return json == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private Long customRole(String name, String rank, String permission) {
        jdbcTemplate.update("INSERT INTO company_roles (company_id, role_name, role_rank, created_at, updated_at) "
                + "VALUES (?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", companyId, name, rank);
        Long roleId = jdbcTemplate.queryForObject("SELECT company_role_id FROM company_roles WHERE company_id = ? "
                + "AND role_name = ?", Long.class, companyId, name);
        if (permission != null) {
            jdbcTemplate.update("INSERT INTO company_role_permissions (company_role_id, permission_key) VALUES (?, ?)",
                    roleId, permission);
        }
        return roleId;
    }

    private UserAccount person(String role, Long customRoleId, String name) {
        UserAccount person = testTenants.user(companyId, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE),
                role.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8), name);
        jdbcTemplate.update("UPDATE user_accounts SET company_role = ?, custom_role_id = ? WHERE user_account_id = ?",
                role, customRoleId, person.getUserAccountId());
        return testTenants.allRows(UserAccount.class).stream()
                .filter(row -> row.getUserAccountId().equals(person.getUserAccountId())).findFirst().orElseThrow();
    }
}
