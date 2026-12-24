package com.securedev.backend.testgate;

import com.securedev.backend.testgate.dto.ProjectTestsResponse;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Feature T: a project's test definition (proposed from the repository, confirmed with project.settings.manage —
 * the I3 propose/confirm model) and its gate mode. Members read it; only project.settings.manage changes it.
 */
public interface ProjectTestService {

    ProjectTestsResponse getProjectTests(Long actingUserAccountId, Long sharedProjectId);

    /** The body follows the services.yaml {@code test:} section; 400 with the problems, 403 without the permission. */
    ProjectTestsResponse confirmTestDefinition(Long actingUserAccountId, Long sharedProjectId, Map<String, Object> rawDefinition);

    ProjectTestsResponse changeGateMode(Long actingUserAccountId, Long sharedProjectId, String gateMode);

    /** Internal (repository proposals): PROPOSED only; a proposal equal to the confirmed definition is dropped. */
    void recordRepositoryProposal(Long sharedProjectId, TestDefinition proposedDefinition, TestDefinitionSource source,
                                  List<String> problems);

    /** Internal (runs and the gate, after their own access checks). */
    Optional<ConfirmedTestDefinition> findConfirmedTestDefinition(Long sharedProjectId);

    /** Internal: OFF until a definition is confirmed; then the chosen mode (REQUIRED if none was chosen). */
    TestGateMode effectiveGateMode(Long sharedProjectId);
}
