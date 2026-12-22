package com.securedev.backend.git;

/** Kind of uncommitted change in a workspace (from `git status --porcelain`). */
public enum GitChangeType {
    MODIFIED,
    ADDED,
    DELETED,
    RENAMED,
    UNTRACKED,
    OTHER
}
