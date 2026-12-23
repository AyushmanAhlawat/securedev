package com.securedev.backend.access;

import com.jayway.jsonpath.JsonPath;
import com.securedev.backend.audit.AuditEvent;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.auth.SignInMethod;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.company.CompanyContext;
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
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.hamcrest.Matchers.hasItems;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feature O3: built-in and custom roles, members (list, change role, remove), and the rules: no escalation, only
 * owners manage owners, always one owner. Real sign-in sessions.
 */
@SpringBootTest
@AutoConfigureMockMvc
@org.springframework.test.context.event.RecordApplicationEvents
class RolesAndMembersApiTest {

    @Autowired private org.springframework.test.context.event.ApplicationEvents applicationEvents;

    @Autowired private MockMvc mockMvc;
    @Autowired private TestTenants testTenants;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserSessionService userSessionService;
    @Autowired private SharedProjectRepository sharedProjectRepository;
    @Autowired private ProjectMemberRepository projectMemberRepository;
    @Autowired private PermissionService permissionService;
    @Autowired private CompanyContext companyContext;

    private Long companyId;
    private UserAccount owner;
    private String suffix;

    @BeforeEach
    void company() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        companyId = testTenants.newCompanyId();
        owner = person("OWNER", null);
    }

    @Test
    void builtInRolesAreListedWithTheirPermissionsAndOnlyManagersSeeThem() throws Exception {
        mockMvc.perform(get("/api/v1/roles").session(sessionOf(owner))).andExpect(status().isOk())
                .andExpect(jsonPath("$.permissions.length()").value(Permission.values().length))
                .andExpect(jsonPath("$.roles[0].role").value("OWNER"))
                .andExpect(jsonPath("$.roles[1].role").value("ADMIN"))
                .andExpect(jsonPath("$.roles[2].role").value("DEVELOPER"))
                .andExpect(jsonPath("$.roles[2].permissions[0]").value("project.code.write"))
                .andExpect(jsonPath("$.roles[3].role").value("VIEWER"))
                .andExpect(jsonPath("$.roles[3].permissions.length()").value(0))
                .andExpect(jsonPath("$.roles[0].memberCount").value(1))
                .andExpect(jsonPath("$.roles[0].grantable").value(true));
        mockMvc.perform(get("/api/v1/roles").session(sessionOf(person("DEVELOPER", null))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/members").session(sessionOf(person("VIEWER", null))))
                .andExpect(status().isForbidden());
    }

    @Test
    void customRolesCannotHoldMoreThanTheirCreatorAndInUseRolesStay() throws Exception {
        MockHttpSession ownerSession = sessionOf(owner);
        Long recruiterRole = createRole(ownerSession, "Recruiter " + suffix,
                "members.invite", "roles.manage", "project.members.manage").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString().transform(body ->
                        ((Number) JsonPath.read(body, "$.customRoleId")).longValue());
        createRole(ownerSession, "Recruiter " + suffix, "members.invite").andExpect(status().isConflict());
        createRole(ownerSession, "admin", "members.invite").andExpect(status().isConflict()); // a built-in name
        createRole(ownerSession, "Odd " + suffix, "rocket.launch").andExpect(status().isBadRequest());

        UserAccount recruiter = person("CUSTOM", recruiterRole);
        MockHttpSession recruiterSession = sessionOf(recruiter);
        createRole(recruiterSession, "Superuser " + suffix, "github.manage").andExpect(status().isForbidden());
        createRole(recruiterSession, "Helper " + suffix, "members.invite").andExpect(status().isCreated());
        Long adminLike = createRole(ownerSession, "Lead " + suffix, "members.manage", "github.manage")
                .andReturn().getResponse().getContentAsString().transform(body ->
                        ((Number) JsonPath.read(body, "$.customRoleId")).longValue());
        UserAccount helperMember = person("CUSTOM", recruiterRole);
        mockMvc.perform(put("/api/v1/roles/{id}", recruiterRole).session(ownerSession)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Recruiter " + suffix
                                + "\",\"permissions\":[\"members.invite\",\"roles.manage\"]}"))
                .andExpect(status().isOk());
        assertTrue(applicationEvents.stream(com.securedev.backend.member.MemberAccessChangedEvent.class)
                .anyMatch(event -> event.userAccountId().equals(helperMember.getUserAccountId())),
                "members of an edited custom role are re-checked");
        mockMvc.perform(put("/api/v1/roles/{id}", adminLike).session(recruiterSession)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Lead\",\"permissions\":[]}"))
                .andExpect(status().isForbidden()); // a role more powerful than the editor

        mockMvc.perform(delete("/api/v1/roles/{id}", recruiterRole).session(ownerSession))
                .andExpect(status().isConflict()); // still in use
        mockMvc.perform(delete("/api/v1/roles/{id}", adminLike).session(ownerSession))
                .andExpect(status().isNoContent());
        assertEquals(3, targetsOf(AuditEventType.ROLE_CREATED).size());
        assertEquals(1, targetsOf(AuditEventType.ROLE_DELETED).size());
    }

    @Test
    void rolesAreGivenWithoutEscalationOnlyOwnersManageOwnersAndOneOwnerAlwaysRemains() throws Exception {
        UserAccount admin = person("ADMIN", null);
        UserAccount developer = person("DEVELOPER", null);
        MockHttpSession ownerSession = sessionOf(owner);
        MockHttpSession adminSession = sessionOf(admin);

        mockMvc.perform(get("/api/v1/members").session(ownerSession)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].roleName").value("Owner"))
                .andExpect(jsonPath("$[0].you").value(true));
        changeRole(adminSession, developer, "VIEWER").andExpect(status().isOk())
                .andExpect(jsonPath("$.roleName").value("Viewer"));
        changeRole(adminSession, developer, "OWNER").andExpect(status().isForbidden()); // only owners make owners
        changeRole(adminSession, owner, "DEVELOPER").andExpect(status().isForbidden()); // only owners manage owners
        changeRole(ownerSession, owner, "ADMIN").andExpect(status().isConflict()); // the last owner stays
        changeRole(ownerSession, admin, "OWNER").andExpect(status().isOk());
        changeRole(ownerSession, owner, "ADMIN").andExpect(status().isOk()); // now someone else owns it

        Long inviterRole = createRole(sessionOf(admin), "Manager " + suffix, "members.manage")
                .andReturn().getResponse().getContentAsString().transform(body ->
                        ((Number) JsonPath.read(body, "$.customRoleId")).longValue());
        MockHttpSession managerSession = sessionOf(person("CUSTOM", inviterRole));
        changeRole(managerSession, developer, "ADMIN").andExpect(status().isForbidden()); // escalation
        changeRole(managerSession, developer, "VIEWER").andExpect(status().isOk());
        assertTrue(targetsOf(AuditEventType.MEMBER_ROLE_CHANGED).contains(
                "user #" + developer.getUserAccountId() + ": Developer -> Viewer"));
        // O3-G4: every role change re-checks the member's open terminals, previews and containers.
        assertTrue(applicationEvents.stream(com.securedev.backend.member.MemberAccessChangedEvent.class)
                .anyMatch(event -> event.userAccountId().equals(developer.getUserAccountId()) && !event.removed()));
    }

    @Test
    void removingAMemberEndsTheirSessionsAndProjectAccessAndTheyCannotSignInAgain() throws Exception {
        UserAccount developer = person("DEVELOPER", null);
        MockHttpSession developerSession = sessionOf(developer);
        SharedProject project = projectOwnedBy(owner);
        projectMemberRepository.save(new ProjectMember(project, developer, ProjectMemberRole.MEMBER, "src", owner));
        MockHttpSession ownerSession = sessionOf(owner);

        mockMvc.perform(delete("/api/v1/members/{id}", owner.getUserAccountId()).session(ownerSession))
                .andExpect(status().isBadRequest()); // not yourself
        mockMvc.perform(delete("/api/v1/members/{id}", owner.getUserAccountId()).session(sessionOf(person("ADMIN", null))))
                .andExpect(status().isForbidden()); // admins do not remove owners
        mockMvc.perform(delete("/api/v1/members/{id}", developer.getUserAccountId()).session(ownerSession))
                .andExpect(status().isNoContent());

        assertTrue(applicationEvents.stream(com.securedev.backend.member.MemberAccessChangedEvent.class)
                .anyMatch(event -> event.userAccountId().equals(developer.getUserAccountId()) && event.removed()));
        assertEquals("REMOVED", jdbcTemplate.queryForObject(
                "SELECT user_status FROM user_accounts WHERE user_account_id = ?", String.class, developer.getUserAccountId()));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_sessions WHERE user_account_id = ? "
                + "AND revoked_at IS NULL", Integer.class, developer.getUserAccountId()));
        assertTrue(projectMemberRepository.findMembership(companyId, project.getSharedProjectId(),
                developer.getUserAccountId()).isEmpty());
        mockMvc.perform(get("/api/v1/me").session(developerSession)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/members").session(ownerSession))
                .andExpect(jsonPath("$.length()").value(2)); // removed members are not listed
        assertEquals(List.of("user #" + developer.getUserAccountId() + ": 1 project access(es), 1 session(s)"),
                targetsOf(AuditEventType.MEMBER_REMOVED));
        assertTrue(permissionService.permissionsOf(testTenants.allRows(UserAccount.class).stream()
                .filter(row -> row.getUserAccountId().equals(developer.getUserAccountId())).findFirst()
                .orElseThrow()).isEmpty());
    }

    @Test
    void aMemberWhoConnectedAProjectCannotBeRemovedYet() throws Exception {
        UserAccount admin = person("ADMIN", null);
        projectOwnedBy(admin);
        mockMvc.perform(delete("/api/v1/members/{id}", admin.getUserAccountId()).session(sessionOf(owner)))
                .andExpect(status().isConflict());
    }

    @Test
    void projectPermissionsComeFromTheRoleAndTheProjectOwnerHoldsThemAll() throws Exception {
        UserAccount developer = person("DEVELOPER", null);
        UserAccount viewer = person("VIEWER", null);
        UserAccount stranger = person("ADMIN", null);
        SharedProject project = projectOwnedBy(owner);
        projectMemberRepository.save(new ProjectMember(project, developer, ProjectMemberRole.MEMBER, null, owner));
        projectMemberRepository.save(new ProjectMember(project, viewer, ProjectMemberRole.MEMBER, null, owner));
        Long projectId = project.getSharedProjectId();

        assertTrue(may(developer, projectId, Permission.PROJECT_CODE_WRITE));
        assertTrue(!may(developer, projectId, Permission.PROJECT_SETTINGS_MANAGE));
        assertTrue(!may(viewer, projectId, Permission.PROJECT_CODE_WRITE));
        assertTrue(may(owner, projectId, Permission.PROJECT_SETTINGS_MANAGE));
        // ADMIN holds projects.manage: manages projects it is not a member of.
        assertTrue(may(stranger, projectId, Permission.PROJECT_MEMBERS_MANAGE));
        mockMvc.perform(get("/api/v1/me").session(sessionOf(owner)))
                .andExpect(jsonPath("$.permissions", hasItems("members.manage", "roles.manage")));
    }

    @Test
    void aTeamLeadCannotRaiseThemselvesTouchOwnersOrAdminsAndOnlyGivesRolesWithinTheirOwn() throws Exception {
        UserAccount admin = person("ADMIN", null);
        MockHttpSession ownerSession = sessionOf(owner);
        Long teamLead = createRole(ownerSession, "Team lead " + suffix, "members.invite", "members.manage",
                "project.members.manage").andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()
                .transform(body -> ((Number) JsonPath.read(body, "$.customRoleId")).longValue());
        UserAccount lead = person("CUSTOM", teamLead);
        UserAccount viewer = person("VIEWER", null);
        MockHttpSession leadSession = sessionOf(lead);

        changeRole(leadSession, lead, "ADMIN").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("You can't give a role with permissions you don't have yourself"));
        changeRole(leadSession, owner, "VIEWER").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Only owners can change or remove an owner"));
        changeRole(leadSession, admin, "VIEWER").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This member's role has permissions you don't have"));
        mockMvc.perform(delete("/api/v1/members/{id}", admin.getUserAccountId()).session(leadSession))
                .andExpect(status().isForbidden());
        createRole(leadSession, "Escalated " + suffix, "github.manage").andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/roles").session(leadSession)).andExpect(status().isOk())
                .andExpect(jsonPath("$.roles[?(@.role == 'OWNER')].grantable").value(org.hamcrest.Matchers.contains(false)))
                .andExpect(jsonPath("$.roles[?(@.role == 'ADMIN')].grantable").value(org.hamcrest.Matchers.contains(false)))
                .andExpect(jsonPath("$.roles[?(@.role == 'DEVELOPER')].grantable").value(org.hamcrest.Matchers.contains(false)))
                .andExpect(jsonPath("$.roles[?(@.role == 'VIEWER')].grantable").value(org.hamcrest.Matchers.contains(true)))
                .andExpect(jsonPath("$.roles[?(@.role == 'CUSTOM')].grantable").value(org.hamcrest.Matchers.contains(true)));
        changeRole(leadSession, viewer, "CUSTOM:" + teamLead).andExpect(status().isBadRequest()); // not a role name
        mockMvc.perform(put("/api/v1/members/{id}/role", viewer.getUserAccountId()).session(leadSession)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"customRoleId\":" + teamLead + "}"))
                .andExpect(status().isOk()); // a role within their own permissions

        SharedProject project = projectOwnedBy(owner);
        projectMemberRepository.save(new ProjectMember(project, lead, ProjectMemberRole.MEMBER, null, owner));
        assertTrue(!may(lead, project.getSharedProjectId(), Permission.PROJECT_CODE_WRITE), "read-only in code");
        assertTrue(may(lead, project.getSharedProjectId(), Permission.PROJECT_MEMBERS_MANAGE));
        assertTrue(!may(lead, project.getSharedProjectId(), Permission.PROJECT_SETTINGS_MANAGE));
        assertEquals("CUSTOM", jdbcTemplate.queryForObject("SELECT company_role FROM user_accounts WHERE user_account_id = ?",
                String.class, lead.getUserAccountId())); // unchanged by the refused attempts
    }

    @Test
    void theOnlyActiveOwnerCannotBeRemovedEvenByAnotherOwnerWhoHasNotJoinedYet() throws Exception {
        UserAccount legacyOwner = person("OWNER", null);
        jdbcTemplate.update("UPDATE user_accounts SET user_status = 'INVITED' WHERE user_account_id = ?",
                legacyOwner.getUserAccountId());
        mockMvc.perform(delete("/api/v1/members/{id}", owner.getUserAccountId()).session(sessionOf(legacyOwner)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The company needs at least one owner. Make someone else an owner first."));
        changeRole(sessionOf(legacyOwner), owner, "ADMIN").andExpect(status().isConflict());
        assertEquals("ACTIVE", jdbcTemplate.queryForObject("SELECT user_status FROM user_accounts WHERE user_account_id = ?",
                String.class, owner.getUserAccountId()));
    }

    // ---------- helpers ----------

    private boolean may(UserAccount userAccount, Long projectId, Permission permission) {
        return companyContext.callAs(companyId,
                () -> permissionService.hasProjectPermission(userAccount.getUserAccountId(), projectId, permission));
    }

    private UserAccount person(String role, Long customRoleId) {
        UserAccount person = testTenants.user(companyId, ThreadLocalRandom.current().nextLong(1L, Long.MAX_VALUE),
                role.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8), role + " person");
        jdbcTemplate.update("UPDATE user_accounts SET company_role = ?, custom_role_id = ? WHERE user_account_id = ?",
                role, customRoleId, person.getUserAccountId());
        return testTenants.allRows(UserAccount.class).stream()
                .filter(row -> row.getUserAccountId().equals(person.getUserAccountId())).findFirst().orElseThrow();
    }

    private SharedProject projectOwnedBy(UserAccount projectOwner) {
        SharedProject project = sharedProjectRepository.save(new SharedProject("acme-" + suffix,
                "repo-" + UUID.randomUUID().toString().substring(0, 6), "main", projectOwner));
        projectMemberRepository.save(new ProjectMember(project, projectOwner, ProjectMemberRole.OWNER, null,
                projectOwner));
        return project;
    }

    private MockHttpSession sessionOf(UserAccount userAccount) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        userSessionService.start(userAccount, SignInMethod.PASSWORD, request);
        return (MockHttpSession) request.getSession(false);
    }

    private ResultActions createRole(MockHttpSession session, String name, String... permissions) throws Exception {
        StringBuilder keys = new StringBuilder();
        for (String permission : permissions) {
            keys.append(keys.isEmpty() ? "" : ",").append('"').append(permission).append('"');
        }
        return mockMvc.perform(post("/api/v1/roles").session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + name + "\",\"permissions\":[" + keys + "]}"));
    }

    private ResultActions changeRole(MockHttpSession session, UserAccount member, String role) throws Exception {
        return mockMvc.perform(put("/api/v1/members/{id}/role", member.getUserAccountId()).session(session)
                .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"" + role + "\"}"));
    }

    private List<String> targetsOf(AuditEventType auditEventType) {
        return testTenants.allRows(AuditEvent.class).stream()
                .filter(audit -> companyId.equals(audit.getCompanyId()) && audit.getAuditEventType() == auditEventType)
                .map(AuditEvent::getAuditTargetDescription).toList();
    }
}
