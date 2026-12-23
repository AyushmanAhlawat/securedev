package com.securedev.backend.user;

/**
 * Feature O3: a member's company role. The four built-in roles have fixed permissions (see access.BuiltInRoles);
 * CUSTOM means the permissions of the member's custom role (user_accounts.custom_role_id).
 */
public enum CompanyRole {
    OWNER,
    ADMIN,
    DEVELOPER,
    VIEWER,
    CUSTOM
}
