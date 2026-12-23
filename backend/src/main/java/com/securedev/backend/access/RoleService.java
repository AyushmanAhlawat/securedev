package com.securedev.backend.access;

import com.securedev.backend.access.RoleResponses.CustomRoleRequest;
import com.securedev.backend.access.RoleResponses.RoleResponse;
import com.securedev.backend.access.RoleResponses.RolesResponse;
import com.securedev.backend.user.UserAccount;

import java.util.Set;

/**
 * Feature O3: built-in roles (fixed) and the company's custom roles; and the one rule for giving a role to someone:
 * OWNER only by owners, any other role only with every permission it holds (no escalation).
 */
public interface RoleService {

    /** For roles.manage, members.invite or members.manage. */
    RolesResponse listRoles();

    RoleResponse createRole(CustomRoleRequest request);

    RoleResponse updateRole(Long customRoleId, CustomRoleRequest request);

    void deleteRole(Long customRoleId);

    /**
     * @param role         OWNER, ADMIN, DEVELOPER or VIEWER; or null/CUSTOM with customRoleId
     * @throws org.springframework.web.server.ResponseStatusException 400 unknown role
     */
    RoleAssignment resolve(String role, Long customRoleId);

    Set<Permission> permissionsOf(RoleAssignment roleAssignment);

    String nameOf(RoleAssignment roleAssignment);

    /** @throws org.springframework.web.server.ResponseStatusException 403 when granter may not give it */
    void requireMayGrant(UserAccount granter, RoleAssignment roleAssignment);

    boolean mayGrant(UserAccount granter, RoleAssignment roleAssignment);
}
