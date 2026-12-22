package com.securedev.backend.git;

/** Result of merging the default branch into a workspace's current branch. Stored as text: never rename. */
public enum GitMergeOutcome {
    /** A merge commit was created (member = author, SecureDev = committer). */
    MERGED,
    /** The current branch had no own commits: it now points at the default branch's commit. */
    FAST_FORWARDED,
    /** Nothing new on the default branch. */
    UP_TO_DATE,
    /** Conflicting changes: the merge was aborted and the workspace is exactly as before. */
    CONFLICT
}
