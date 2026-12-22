package com.securedev.backend.project;

import java.util.regex.Pattern;

/** The one rule for a default branch name SecureDev stores (it ends up in git commands and URLs). */
public final class DefaultBranchNames {

    private static final Pattern DEFAULT_BRANCH_NAME_PATTERN = Pattern.compile("^[A-Za-z0-9._/-]{1,255}$");

    private DefaultBranchNames() {
    }

    public static boolean isValid(String branchName) {
        return branchName != null && DEFAULT_BRANCH_NAME_PATTERN.matcher(branchName).matches()
                && !branchName.contains("..") && !branchName.startsWith("-") && !branchName.startsWith("/")
                && !branchName.endsWith("/") && !branchName.endsWith(".lock");
    }
}
