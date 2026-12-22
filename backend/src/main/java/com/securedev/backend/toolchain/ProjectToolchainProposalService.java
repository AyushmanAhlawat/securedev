package com.securedev.backend.toolchain;

import com.securedev.backend.project.SharedProjectConnectedEvent;

/**
 * Reads the repo's mise.toml / .mise.toml / .tool-versions from the project's MIRROR at the default
 * branch (git, no checkout) and stores what it finds as PROPOSED. Never confirms, never installs.
 */
public interface ProjectToolchainProposalService {

    /**
     * Uses the existing mirror only (no network). Failures are logged without paths or content and never thrown.
     *
     * @return the number of proposed tools, or -1 if there is no mirror yet or reading failed
     */
    int proposeToolchainsFromMirror(Long sharedProjectId, String defaultBranchName);

    /**
     * After a connect: clones (or refreshes) the mirror with a short-lived App token, then proposes.
     * Runs on a background worker; failures are logged without paths, tokens or content.
     */
    void proposeToolchainsForConnectedProject(SharedProjectConnectedEvent sharedProjectConnectedEvent);
}
