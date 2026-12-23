package com.securedev.backend.github;

/** Feature O4: what GET /user/memberships/orgs/{org} says about the token's user (O4-G1 owner check). */
public enum GithubOrgMembership {
    /** An active owner of the organization. */
    OWNER,
    /** A member, billing manager, pending, or not in the organization at all. */
    NOT_OWNER,
    /**
     * GitHub refused the check (403): the organization has not accepted the App's "Members: read" permission yet,
     * or blocks the App.
     */
    PERMISSION_NOT_ACCEPTED
}
