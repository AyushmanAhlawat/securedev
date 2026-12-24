package com.securedev.backend.home;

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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Project page, role matrix: the overview says which project permissions the member holds there, and each section's
 * own endpoint serves exactly the members the page would show it to (OWNER, ADMIN not in the project, DEVELOPER with a
 * folder, VIEWER, custom "Auditor"); other projects and other companies are 404.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ProjectOverviewApiTest {

    private static final List<String> ALL_PROJECT_PERMISSIONS = List.of("audit.view", "project.code.write",
            "project.members.manage", "project.preview.manage", "project.services.confirm", "project.settings.manage",
            "project.tests.bypass");

    /** Section → its read endpoint, and whether it needs membership (true) on top of a permission (or none). */
    private record Section(String path, boolean needsMembership, String permission) {
    }

    private static final List<Section> SECTIONS = List.of(
            new Section("/members", false, "project.members.manage"),
            new Section("/build-files", true, null),
            new Section("/toolchains", true, null),
            new Section("/services", true, null),
            new Section("/preview-settings", true, null),
            new Section("/announcements", true, null),
            new Section("/anti-leak-settings", true, null),
            new Section("/tests", true, null),
            new Section("/audit-events", true, "audit.view"));

    @Autowired private MockMvc mockMvc;
    @Autowired private TestTenants testTenants;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserSessionService userSessionService;
    @Autowired private SharedProjectRepository sharedProjectRepository;
    @Autowired private ProjectMemberRepository projectMemberRepository;

    private Long companyId;
    private String suffix;
    private UserAccount owner;
    private UserAccount admin;
    private UserAccount developer;
    private UserAccount viewer;
    private UserAccount auditor;
    private SharedProject payflow;
    private SharedProject docs;

    @BeforeEach
    void companyWithRoles() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        companyId = testTenants.newCompanyId();
        testTenants.linkGithubInstallation(companyId, ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE));
        owner = person(companyId, "OWNER", null);
        admin = person(companyId, "ADMIN", null);
        developer = person(companyId, "DEVELOPER", null);
        viewer = person(companyId, "VIEWER", null);
        jdbcTemplate.update("INSERT INTO company_roles (company_id, role_name, created_at, updated_at) "
                + "VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", companyId, "Auditor " + suffix);
        Long auditorRole = jdbcTemplate.queryForObject("SELECT company_role_id FROM company_roles WHERE role_name = ?",
                Long.class, "Auditor " + suffix);
        jdbcTemplate.update("INSERT INTO company_role_permissions (company_role_id, permission_key) VALUES (?, 'audit.view')",
                auditorRole);
        auditor = person(companyId, "CUSTOM", auditorRole);
        payflow = project(owner, "payflow");
        docs = project(owner, "docs");
        projectMemberRepository.save(new ProjectMember(payflow, developer, ProjectMemberRole.MEMBER, "src", owner));
        projectMemberRepository.save(new ProjectMember(payflow, viewer, ProjectMemberRole.MEMBER, null, owner));
        projectMemberRepository.save(new ProjectMember(docs, auditor, ProjectMemberRole.MEMBER, null, owner));
    }

    @Test
    void eachRoleGetsItsAccessAndPermissionsAndEverySectionAgreesWithThem() throws Exception {
        expect(owner, payflow, true, ALL_PROJECT_PERMISSIONS, null, false);
        expect(admin, payflow, false, ALL_PROJECT_PERMISSIONS, null, false);
        expect(developer, payflow, true, List.of("project.code.write"), "src", false);
        expect(viewer, payflow, true, List.of(), null, true);
        expect(auditor, docs, true, List.of("audit.view"), null, true);
    }

    @Test
    void projectsOutsideTheMembersReachAndOtherCompaniesAreNotFound() throws Exception {
        for (UserAccount outsider : List.of(developer, viewer)) {
            mockMvc.perform(get("/api/v1/projects/{id}/overview", docs.getSharedProjectId()).session(sessionOf(outsider)))
                    .andExpect(status().isNotFound());
        }
        mockMvc.perform(get("/api/v1/projects/{id}/overview", payflow.getSharedProjectId()).session(sessionOf(auditor)))
                .andExpect(status().isNotFound());
        Long otherCompany = testTenants.newCompanyId();
        testTenants.linkGithubInstallation(otherCompany, ThreadLocalRandom.current().nextLong(1_000_000L, Long.MAX_VALUE));
        UserAccount stranger = person(otherCompany, "OWNER", null);
        SharedProject secret = project(stranger, "secret");
        mockMvc.perform(get("/api/v1/projects/{id}/overview", secret.getSharedProjectId()).session(sessionOf(owner)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/projects/{id}/overview", payflow.getSharedProjectId()).session(sessionOf(stranger)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/projects/{id}/overview", payflow.getSharedProjectId())).andExpect(status().isUnauthorized());
    }

    // ---------- helpers ----------

    private void expect(UserAccount person, SharedProject project, boolean member, List<String> permissions, String folder,
                        boolean readOnly) throws Exception {
        MockHttpSession session = sessionOf(person);
        String body = mockMvc.perform(get("/api/v1/projects/{id}/overview", project.getSharedProjectId()).session(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        Map<String, Object> overview = JsonPath.read(body, "$");
        assertEquals(member, JsonPath.read(overview, "$.project.member"));
        assertEquals(permissions, JsonPath.read(overview, "$.permissions"));
        assertEquals(folder, JsonPath.read(overview, "$.project.folder"));
        assertEquals(readOnly, JsonPath.read(overview, "$.project.readOnly"));
        assertEquals("acme-" + suffix + "/" + project.getGithubRepoName(), JsonPath.read(overview, "$.project.name"));

        Set<String> held = Set.copyOf(permissions);
        for (Section section : SECTIONS) {
            boolean shown = (!section.needsMembership() || member) && (section.permission() == null || held.contains(section.permission()));
            int answer = mockMvc.perform(get("/api/v1/projects/{id}" + section.path(), project.getSharedProjectId()).session(session))
                    .andReturn().getResponse().getStatus();
            assertEquals(shown, answer == 200, person.getDisplayName() + " " + section.path() + " answered " + answer);
        }
    }

    private UserAccount person(Long company, String role, Long customRoleId) {
        UserAccount person = testTenants.user(company, null, null, role.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 6));
        jdbcTemplate.update("UPDATE user_accounts SET company_role = ?, custom_role_id = ? WHERE user_account_id = ?",
                role, customRoleId, person.getUserAccountId());
        return testTenants.allRows(UserAccount.class).stream()
                .filter(row -> row.getUserAccountId().equals(person.getUserAccountId())).findFirst().orElseThrow();
    }

    private SharedProject project(UserAccount projectOwner, String name) {
        SharedProject project = sharedProjectRepository.save(new SharedProject("acme-" + suffix, name, "main", projectOwner));
        projectMemberRepository.save(new ProjectMember(project, projectOwner, ProjectMemberRole.OWNER, null, projectOwner));
        return project;
    }

    private MockHttpSession sessionOf(UserAccount userAccount) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        userSessionService.start(userAccount, SignInMethod.PASSWORD, request);
        return (MockHttpSession) request.getSession(false);
    }
}
