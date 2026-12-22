package com.securedev.backend.projectservices;

import com.securedev.backend.company.TenantRepository;

import java.util.Optional;

/** Database access for ProjectServiceDefinition. Used only inside the projectservices module. */
public interface ProjectServiceDefinitionRepository extends TenantRepository<ProjectServiceDefinition, Long> {

    Optional<ProjectServiceDefinition> findByCompanyIdAndSharedProjectIdAndDefinitionState(
            Long companyId, Long sharedProjectId, ProjectServicesState definitionState);
}
