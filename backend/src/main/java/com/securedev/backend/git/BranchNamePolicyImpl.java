package com.securedev.backend.git;

import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

@Component
public class BranchNamePolicyImpl implements BranchNamePolicy {

    static final String MEMBER_BRANCH_PREFIX = "securedev/";
    private static final int MAX_BRANCH_NAME_LENGTH = 255;

    /** Lowercase letters, digits, '.', '_', '-' only: this also rules out spaces, slashes and "@{". */
    private static final Pattern REQUESTED_BRANCH_NAME_PATTERN = Pattern.compile("^[a-z0-9._-]{1,50}$");
    /** GitHub login rules: letters, digits, single hyphens, max 39 chars. */
    private static final Pattern GITHUB_LOGIN_PATTERN = Pattern.compile("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})$");
    /** Characters git never allows in ref names: control chars, space, ~ ^ : ? * [ \ and DEL. */
    private static final Pattern FORBIDDEN_REF_CHARACTERS = Pattern.compile("[\\x00-\\x20~^:?*\\[\\\\\\x7F]");

    @Override
    public String buildMemberBranchName(String githubLogin, String requestedName) {
        if (githubLogin == null || !GITHUB_LOGIN_PATTERN.matcher(githubLogin).matches()) {
            throw new IllegalArgumentException("Your GitHub login cannot be used in a branch name");
        }
        String trimmedRequestedName = (requestedName == null) ? "" : requestedName.trim();
        if (!REQUESTED_BRANCH_NAME_PATTERN.matcher(trimmedRequestedName).matches()
                || trimmedRequestedName.startsWith("-")
                || trimmedRequestedName.startsWith(".")) {
            throw new IllegalArgumentException(
                    "Branch name must be 1-50 chars of a-z, 0-9, '.', '_' or '-', not starting with '-' or '.'");
        }
        String memberBranchName = MEMBER_BRANCH_PREFIX + githubLogin + "/" + trimmedRequestedName;
        if (!isValidBranchName(memberBranchName)) {
            throw new IllegalArgumentException("Branch name is not a valid git branch name");
        }
        return memberBranchName;
    }

    @Override
    public boolean isValidBranchName(String branchName) {
        if (branchName == null || branchName.isEmpty() || branchName.length() > MAX_BRANCH_NAME_LENGTH) {
            return false;
        }
        if (branchName.equals("@") || branchName.startsWith("-")
                || branchName.startsWith("/") || branchName.endsWith("/") || branchName.endsWith(".")
                || branchName.contains("..") || branchName.contains("@{") || branchName.contains("//")
                || FORBIDDEN_REF_CHARACTERS.matcher(branchName).find()) {
            return false;
        }
        for (String refNameComponent : branchName.split("/")) {
            if (refNameComponent.startsWith(".") || refNameComponent.endsWith(".lock")) {
                return false;
            }
        }
        return true;
    }
}
