package com.securedev.backend.testgate;

/**
 * Feature T: proposes a project's test definition from its default branch (after a connect and after every
 * default-branch push): the {@code test:} section of .securedev/services.yaml, else what the build files suggest.
 * PROPOSED only: someone with project.settings.manage confirms it.
 */
public interface ProjectTestProposalService {

    /** @return true if a proposal (or its problems) was recorded */
    boolean proposeTestsFromMirror(Long sharedProjectId, String defaultBranchName);
}
