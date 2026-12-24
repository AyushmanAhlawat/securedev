package com.securedev.backend.testgate;

import com.securedev.backend.company.TenantRepository;

import java.util.Optional;

public interface ProjectTestDefinitionRepository extends TenantRepository<ProjectTestDefinition, Long> {

    Optional<ProjectTestDefinition> findByCompanyIdAndSharedProjectIdAndDefinitionState(
            Long companyId, Long sharedProjectId, TestDefinitionState definitionState);
}
