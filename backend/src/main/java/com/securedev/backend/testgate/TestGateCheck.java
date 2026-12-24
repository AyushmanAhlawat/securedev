package com.securedev.backend.testgate;

/**
 * Feature T: what the gate says about one commit in one workspace.
 *
 * @param verdict what the newest run on this commit shows
 * @param blocked REQUIRED and not PASSED: push and pull request answer 409 with {@code message}
 * @param warned  WARN and not PASSED: allowed, recorded
 * @param message why it is not PASSED (null when it is)
 */
public record TestGateCheck(TestGateMode mode, Verdict verdict, boolean blocked, boolean warned, String message) {

    public enum Verdict {
        /** A PASSED run on this commit, from a clean work tree, with the current definition. */
        PASSED,
        /** No run on this commit. */
        NONE,
        RUNNING,
        /** FAILED or TIMED_OUT. */
        FAILED,
        /** It passed, but with uncommitted changes in the work tree (so not this commit alone). */
        DIRTY_TREE,
        /** It passed, but the project's test definition changed since. */
        STALE_DEFINITION
    }
}
