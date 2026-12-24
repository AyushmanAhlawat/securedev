package com.securedev.backend.toolchain;

import com.securedev.backend.toolchain.dto.ProjectToolchainsResponse;
import com.securedev.backend.toolchain.dto.UpdateProjectToolchainsRequest;

import java.util.Map;

/**
 * Which tool versions each project uses. Repo files only PROPOSE; the owner CONFIRMS from the
 * admin-approved list, and only confirmed, installed versions reach a container.
 */
public interface ProjectToolchainService {

    /** Any member, whatever the project status. @throws ResponseStatusException 404 if not a member */
    ProjectToolchainsResponse getProjectToolchains(Long actingUserAccountId, Long sharedProjectId);

    /**
     * Owner only, project ACTIVE. Resolves each requested version to an exact one (installer container),
     * replaces the confirmed list, audits PROJECT_TOOLCHAINS_CHANGED and queues the installs.
     *
     * @throws org.springframework.web.server.ResponseStatusException 404 not a member, 409 project disabled,
     *         403 not the owner, 400 unsupported tool / version not approved / duplicate tool,
     *         503 versions could not be resolved right now
     */
    ProjectToolchainsResponse updateProjectToolchains(Long actingUserAccountId, Long sharedProjectId,
                                                      UpdateProjectToolchainsRequest updateProjectToolchainsRequest);

    /** Internal (repo files): replaces the PROPOSED list. Never confirms anything. */
    void replaceProposedToolchains(Long sharedProjectId, Map<String, String> proposedRequestedVersions);

    /**
     * Feature T: a test run found this tool missing → PROPOSED for the owner to confirm, unless the project already
     * has it proposed or confirmed. Unsupported tools or versions are ignored. @return true if a proposal was added
     */
    boolean proposeMissingToolchain(Long sharedProjectId, String toolName, String requestedVersion);

    /**
     * Internal (terminal module, after its own access checks): the store layout for the project's
     * confirmed versions, and marks them as used.
     *
     * @throws org.springframework.web.server.ResponseStatusException 409 "Toolchain not ready" until every
     *         confirmed version is READY on this server
     */
    WorkspaceToolchainLayout requireReadyWorkspaceToolchain(Long sharedProjectId);
}
