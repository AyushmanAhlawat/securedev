package com.securedev.backend.githubwebhook;

import java.util.regex.Pattern;

/** Commit ids as GitHub sends them in push payloads (SHA-1, 40 lowercase hex). */
final class GitCommitIds {

    static final String ZERO_COMMIT_ID = "0".repeat(40);
    private static final Pattern COMMIT_ID_PATTERN = Pattern.compile("^[0-9a-f]{40}$");

    private GitCommitIds() {
    }

    static boolean isValid(String commitId) {
        return commitId != null && COMMIT_ID_PATTERN.matcher(commitId).matches();
    }

    static boolean isZero(String commitId) {
        return ZERO_COMMIT_ID.equals(commitId);
    }
}
