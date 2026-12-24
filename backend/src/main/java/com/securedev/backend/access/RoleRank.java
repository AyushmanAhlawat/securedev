package com.securedev.backend.access;

/**
 * Feature M: who may message whom without limits. OWNER > ADMIN > DEVELOPER > VIEWER; a custom role is ranked like
 * one of ADMIN, DEVELOPER (default) or VIEWER, chosen when it is created (never above the creator's own rank).
 */
public enum RoleRank {
    VIEWER(1),
    DEVELOPER(2),
    ADMIN(3),
    OWNER(4);

    private final int level;

    RoleRank(int level) {
        this.level = level;
    }

    public boolean isBelow(RoleRank other) {
        return level < other.level;
    }

    /** A custom role's rank: never OWNER. */
    public static RoleRank customRank(String value) {
        RoleRank rank = value == null || value.isBlank() ? DEVELOPER : RoleRank.valueOf(value);
        if (rank == OWNER) {
            throw new IllegalArgumentException("A custom role cannot have the owner's rank");
        }
        return rank;
    }
}
