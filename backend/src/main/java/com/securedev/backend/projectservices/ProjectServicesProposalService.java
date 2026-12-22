package com.securedev.backend.projectservices;

import com.securedev.backend.project.SharedProjectConnectedEvent;

/**
 * Reads .securedev/services.yaml from the project's MIRROR at the default branch (no checkout, size and link
 * checks) and stores it as PROPOSED (or its problems). Never confirms: only the owner does.
 */
public interface ProjectServicesProposalService {

    /**
     * Mirror only, no network. Never throws: failures are logged without paths or content.
     *
     * @return 1 if a proposal (or its problems) changed, 0 if nothing changed or there is no file, -1 no mirror / failure
     */
    int proposeServicesFromMirror(Long sharedProjectId, String defaultBranchName);

    /** After a connect: makes sure the mirror exists (short-lived App token), then proposes. Background only. */
    void proposeServicesForConnectedProject(SharedProjectConnectedEvent sharedProjectConnectedEvent);
}
