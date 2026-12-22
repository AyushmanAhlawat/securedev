package com.securedev.backend.projectservices;

import com.securedev.backend.projectservices.dto.ComposeImportResponse;
import com.securedev.backend.projectservices.dto.ProjectServicesResponse;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Owner-approved project services (decision 1): the repo only PROPOSES; nothing runs until the owner confirms.
 *
 * @throws org.springframework.web.server.ResponseStatusException 404 non-members (hides the project), 403 members
 *         changing anything, 409 disabled project, 400 invalid definition (key names only in the message)
 */
public interface ProjectServicesService {

    /** Owner: confirmed + proposed with values. Members: confirmed images, aliases, ports and env names only. */
    ProjectServicesResponse getProjectServices(Long actingUserAccountId, Long sharedProjectId);

    /** Owner only: validates and confirms (version + 1); audited with counts only. */
    ProjectServicesResponse confirmProjectServices(Long actingUserAccountId, Long sharedProjectId,
                                                   Map<String, Object> rawDefinition);

    /** Owner only: reads the compose file of the default branch (mirror) and returns a proposal to review. */
    ComposeImportResponse importComposeFile(Long actingUserAccountId, Long sharedProjectId);

    /**
     * Internal (from the repo): stores a PROPOSED definition, or the problems of a refused file. Never confirms.
     * A proposal equal to the confirmed definition is dropped (nothing to confirm).
     *
     * @return true if the stored proposal changed
     */
    boolean recordRepositoryProposal(Long sharedProjectId, ProjectServicesDefinition proposedDefinition,
                                     List<String> problems);

    /** Internal: what workspaces of this project run. Empty until the owner confirmed something. */
    Optional<ConfirmedProjectServices> findConfirmedProjectServices(Long sharedProjectId);
}
