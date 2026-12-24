package com.securedev.backend.access;

import java.util.List;

/** Feature O3: what the roles API answers. */
public final class RoleResponses {

    private RoleResponses() {
    }

    public record PermissionResponse(String key, String scope, String description) {
    }

    /**
     * @param role         OWNER, ADMIN, DEVELOPER, VIEWER or CUSTOM
     * @param customRoleId set for CUSTOM
     * @param grantable    may the caller give this role to someone (no escalation)
     */
    public record RoleResponse(String role, Long customRoleId, String name, boolean builtIn, List<String> permissions,
                               long memberCount, boolean grantable, String rank) {
    }

    public record RolesResponse(List<PermissionResponse> permissions, List<RoleResponse> roles) {
    }

    /** @param rank ADMIN, DEVELOPER (default) or VIEWER; never above the caller's own rank (Feature M) */
    public record CustomRoleRequest(String name, List<String> permissions, String rank) {
    }
}
