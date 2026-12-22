package com.securedev.backend.git;

/** Rules for branch names SecureDev creates and accepts. */
public interface BranchNamePolicy {

    /**
     * Builds "securedev/&lt;githubLogin&gt;/&lt;requestedName&gt;".
     * The requested name allows only [a-z0-9._-], 1–50 chars, and must be a valid git ref name.
     *
     * @throws IllegalArgumentException with a safe message if the name is not allowed
     */
    String buildMemberBranchName(String githubLogin, String requestedName);

    /**
     * git check-ref-format rules for a branch name (as "refs/heads/&lt;name&gt;"), plus: no leading "-",
     * max 255 chars. Use on every branch name that comes from a request.
     */
    boolean isValidBranchName(String branchName);
}
