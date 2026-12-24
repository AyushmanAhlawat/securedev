package com.securedev.backend.testgate.dto;

import java.util.List;

/**
 * Feature T: the Tests tab and the Changes panel: whether the project has tests, what the gate says about the
 * current commit, and this workspace's latest runs (newest first, without logs).
 */
public record WorkspaceTestRunsResponse(String workspaceId, boolean testsDefined, GateResponse gate,
                                        List<TestRunResponse> runs) {

    /**
     * @param verdict PASSED, NONE, RUNNING, FAILED, DIRTY_TREE or STALE_DEFINITION (see TestGateCheck)
     * @param blocked push and pull request are refused (REQUIRED); {@code canBypass}: with a reason they are not
     */
    public record GateResponse(String mode, String branchName, String headSha, boolean cleanWorkTree, String verdict,
                               boolean blocked, boolean warned, String message, boolean canBypass) {
    }
}
