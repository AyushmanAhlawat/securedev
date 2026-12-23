package com.securedev.backend.access;

import com.securedev.backend.user.CompanyRole;

/** Feature O3: a role to give someone: a built-in role, or CUSTOM with the custom role's id. */
public record RoleAssignment(CompanyRole companyRole, Long customRoleId) {
}
