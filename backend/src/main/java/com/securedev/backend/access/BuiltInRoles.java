package com.securedev.backend.access;

import com.securedev.backend.user.CompanyRole;

import java.util.EnumSet;
import java.util.Set;

/**
 * Feature O3: what the built-in roles may do (not editable).
 * OWNER: everything, plus what only owners do (manage owners; later: transfer ownership, delete the company).
 * ADMIN: every permission. DEVELOPER: works (changes code) in projects they are added to. VIEWER: read-only there.
 */
public final class BuiltInRoles {

    private BuiltInRoles() {
    }

    public static Set<Permission> permissionsOf(CompanyRole companyRole) {
        return switch (companyRole) {
            case OWNER, ADMIN -> EnumSet.allOf(Permission.class);
            case DEVELOPER -> EnumSet.of(Permission.PROJECT_CODE_WRITE);
            case VIEWER -> EnumSet.noneOf(Permission.class);
            case CUSTOM -> throw new IllegalArgumentException("A custom role's permissions come from its row");
        };
    }
}
