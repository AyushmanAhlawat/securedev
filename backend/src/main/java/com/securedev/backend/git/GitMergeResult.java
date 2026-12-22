package com.securedev.backend.git;

import java.util.List;

/**
 * @param headCommitId      the workspace HEAD after the call (unchanged for UP_TO_DATE and CONFLICT)
 * @param conflictingPaths  ALL conflicting paths (CONFLICT only). SERVER USE: callers filter to what the
 *                          caller may see before sending anything out.
 */
public record GitMergeResult(GitMergeOutcome outcome, String headCommitId, List<String> conflictingPaths) {

    public GitMergeResult {
        conflictingPaths = List.copyOf(conflictingPaths);
    }

    @Override
    public String toString() {
        return "GitMergeResult[" + outcome + ", " + conflictingPaths.size() + " conflicting]";
    }
}
