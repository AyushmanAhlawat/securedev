package com.securedev.backend.testgate;

/**
 * Feature T: code leaves SecureDev (push, pull request) only after the project's tests passed on exactly that commit:
 * a PASSED run in this workspace whose commit is the branch's tip, started on a clean work tree, with the current
 * test definition. Gate modes: OFF (no check), WARN (allowed, audited), REQUIRED (409 unless bypassed).
 */
public interface TestGate {

    /** For the UI and before a push. Access is the caller's job. */
    TestGateCheck check(String workspaceId, Long sharedProjectId, String commitSha);

    /**
     * Before a push or a pull request (the caller holds the workspace's git lock and checked access):
     * REQUIRED and not passed → 409 with the reason; with a bypass reason, project.tests.bypass is needed (else 403)
     * and the bypass is audited (owners are alerted). WARN and not passed → allowed, audited.
     *
     * @param action "push" or "pull request" (for the audit text)
     */
    void requireReleasable(Long actingUserAccountId, String workspaceId, Long sharedProjectId, String action,
                           String branchName, String commitSha, String bypassReason);
}
