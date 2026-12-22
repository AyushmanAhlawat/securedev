package com.securedev.backend.project;

/** A person's role in ONE project (the same person can be OWNER here and MEMBER elsewhere). */
public enum ProjectMemberRole {
    /** Connected the repo; can invite/remove members and see the audit log. */
    OWNER,
    /** Invited; works only inside the shared scope, pushes only to own branch. */
    MEMBER
}