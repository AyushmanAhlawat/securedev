package com.securedev.backend.git;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BranchNamePolicyImplTest {

    private final BranchNamePolicy branchNamePolicy = new BranchNamePolicyImpl();

    @Test
    void validNamesBecomeMemberBranches() {
        assertEquals("securedev/Octo-Cat/f-test", branchNamePolicy.buildMemberBranchName("Octo-Cat", "f-test"));
        assertEquals("securedev/octocat/fix.login_2", branchNamePolicy.buildMemberBranchName("octocat", " fix.login_2 "));
        assertEquals("securedev/octocat/a", branchNamePolicy.buildMemberBranchName("octocat", "a"));
        String fiftyChars = "a".repeat(50);
        assertEquals("securedev/octocat/" + fiftyChars, branchNamePolicy.buildMemberBranchName("octocat", fiftyChars));
    }

    @Test
    void invalidNamesAndLoginsAreRejected() {
        List<String> invalidRequestedNames = List.of(
                "", " ", "Fix", "a b", "a/b", "..", "a..b", "-x", ".x", "x.lock", "x.", "@{x", "a@{1}",
                "a~b", "a^b", "a:b", "a?b", "a*b", "a[b", "a\\b", "a".repeat(51));
        for (String invalidRequestedName : invalidRequestedNames) {
            assertThrows(IllegalArgumentException.class,
                    () -> branchNamePolicy.buildMemberBranchName("octocat", invalidRequestedName),
                    "should reject: " + invalidRequestedName);
        }
        assertThrows(IllegalArgumentException.class, () -> branchNamePolicy.buildMemberBranchName(null, "ok"));
        assertThrows(IllegalArgumentException.class, () -> branchNamePolicy.buildMemberBranchName("bad login", "ok"));
        assertThrows(IllegalArgumentException.class, () -> branchNamePolicy.buildMemberBranchName("-octo", "ok"));
    }

    /** Our rules must agree with real `git check-ref-format` (plus our extra "no leading '-'" and "not @"). */
    @Test
    void branchNameValidationMatchesGitCheckRefFormat() throws IOException, InterruptedException {
        List<String> branchNames = List.of(
                "main", "develop", "feature/x", "securedev/Octo/f-test", "v1.2",
                "a..b", "a/.x", ".x", "a.lock", "a/b.lock/c", "a b", "a~b", "a^b", "a:b", "a?b", "a*b", "a[b",
                "a\\b", "a//b", "/a", "a/", "a.", "a@{b", "tab\tname");
        for (String branchName : branchNames) {
            assertEquals(gitAcceptsBranchName(branchName), branchNamePolicy.isValidBranchName(branchName),
                    "disagrees with git for: " + branchName);
        }
        assertFalse(branchNamePolicy.isValidBranchName("-main"), "leading '-' could look like an option");
        assertFalse(branchNamePolicy.isValidBranchName("@"));
        assertFalse(branchNamePolicy.isValidBranchName(null));
        assertFalse(branchNamePolicy.isValidBranchName("a".repeat(256)));
        assertTrue(branchNamePolicy.isValidBranchName("a".repeat(255)));
    }

    private static boolean gitAcceptsBranchName(String branchName) throws IOException, InterruptedException {
        Process gitProcess = new ProcessBuilder("git", "check-ref-format", "refs/heads/" + branchName)
                .redirectErrorStream(true).start();
        gitProcess.getInputStream().readAllBytes();
        return gitProcess.waitFor() == 0;
    }
}
