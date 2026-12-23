package com.securedev.backend.project;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;

import com.securedev.backend.company.TestTenants;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.user.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ProjectAuditEventApiTest {

    @Autowired
    private TestTenants testTenants;
    /** Feature O1: every test works in a fresh company. */
    private Long companyId;

    private static final Long SIGNED_IN_USER_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditService auditService;

    @MockitoBean
    private CurrentUserProvider currentUserProvider;

    @MockitoBean
    private ProjectAccessPolicy projectAccessPolicy;

    /** Feature O3: who may view the audit log is the permission service's answer (audit.view). */
    @MockitoBean
    private PermissionService permissionService;

    @BeforeEach
    void signIn() {
        companyId = testTenants.newCompanyId();
        when(currentUserProvider.getCurrentCompanyId()).thenReturn(companyId);
        when(currentUserProvider.getCurrentUserAccountId()).thenReturn(SIGNED_IN_USER_ID);
    }

    private void grantRole(Long sharedProjectId, ProjectMemberRole projectMemberRole) {
        when(projectAccessPolicy.requireProjectMembership(SIGNED_IN_USER_ID, sharedProjectId))
                .thenReturn(new ProjectAccessGrant(sharedProjectId, SIGNED_IN_USER_ID, projectMemberRole, null));
        when(permissionService.hasProjectPermission(SIGNED_IN_USER_ID, sharedProjectId, Permission.AUDIT_VIEW))
                .thenReturn(projectMemberRole == ProjectMemberRole.OWNER);
    }

    @Test
    void ownerSeesOnlyThisProjectsEvents() throws Exception {
        Long sharedProjectId = 9001L;
        grantRole(sharedProjectId, ProjectMemberRole.OWNER);
        auditService.recordAuditEvent(AuditEventType.FILE_OPENED, 2L, sharedProjectId, "src/App.java");
        auditService.recordAuditEvent(AuditEventType.FILE_SAVED, 2L, sharedProjectId, "src/App.java");
        auditService.recordAuditEvent(AuditEventType.FILE_SAVED, 2L, 9999L, "other project");

        mockMvc.perform(get("/api/v1/projects/{id}/audit-events", sharedProjectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].auditTargetDescription").value("src/App.java"));
    }

    @Test
    void limitCapsTheNumberOfRows() throws Exception {
        Long sharedProjectId = 9002L;
        grantRole(sharedProjectId, ProjectMemberRole.OWNER);
        for (int eventNumber = 0; eventNumber < 3; eventNumber++) {
            auditService.recordAuditEvent(AuditEventType.FILE_OPENED, 2L, sharedProjectId, "f" + eventNumber);
        }

        mockMvc.perform(get("/api/v1/projects/{id}/audit-events", sharedProjectId).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void memberGetsForbidden() throws Exception {
        Long sharedProjectId = 9003L;
        grantRole(sharedProjectId, ProjectMemberRole.MEMBER);

        mockMvc.perform(get("/api/v1/projects/{id}/audit-events", sharedProjectId))
                .andExpect(status().isForbidden());
    }

    @Test
    void strangerGetsNotFound() throws Exception {
        Long sharedProjectId = 9004L;
        when(projectAccessPolicy.requireProjectMembership(SIGNED_IN_USER_ID, sharedProjectId))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));

        mockMvc.perform(get("/api/v1/projects/{id}/audit-events", sharedProjectId))
                .andExpect(status().isNotFound());
    }
}