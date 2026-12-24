package com.securedev.backend.access;

import com.securedev.backend.user.UserAccount;

import java.util.Set;

/**
 * Feature O3: the one place that answers "may this person do this?". Company permissions come from the member's
 * role; project permissions also need project access (membership, or PROJECTS_MANAGE for every project). The member
 * who connected a project (its project OWNER) holds every project permission there.
 */
public interface PermissionService {

    /** Everything this member's role grants (empty for REMOVED accounts). */
    Set<Permission> permissionsOf(UserAccount userAccount);

    boolean has(UserAccount userAccount, Permission permission);

    /**
     * The signed-in member, if their role grants the permission.
     *
     * @throws org.springframework.web.server.ResponseStatusException 401 signed out, 403 without the permission
     */
    UserAccount requirePermission(Permission permission);

    /** Does this member hold a PROJECT permission in this project (membership or PROJECTS_MANAGE included)? */
    boolean hasProjectPermission(Long userAccountId, Long sharedProjectId, Permission permission);

    /**
     * @throws org.springframework.web.server.ResponseStatusException 404 without access to the project (it is not
     *         revealed), 403 with access but without the permission
     */
    void requireProjectPermission(Long userAccountId, Long sharedProjectId, Permission permission);

    /** No escalation: may this member grant a role (or a set of permissions) at all? */
    boolean mayGrant(UserAccount granter, Set<Permission> permissions);

    boolean isOwner(UserAccount userAccount);

    /** Feature M: OWNER > ADMIN > DEVELOPER > VIEWER; a custom role's rank comes from its row. */
    RoleRank rankOf(UserAccount userAccount);
}
