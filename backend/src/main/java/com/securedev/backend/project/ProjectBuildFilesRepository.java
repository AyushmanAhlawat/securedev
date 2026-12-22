package com.securedev.backend.project;

import com.securedev.backend.company.TenantRepository;

import java.util.Optional;

/** Database access for ProjectBuildFiles. Used only inside the project package. */
public interface ProjectBuildFilesRepository extends TenantRepository<ProjectBuildFiles, Long> {

    Optional<ProjectBuildFiles> findByCompanyIdAndSharedProjectId(Long companyId, Long sharedProjectId);
}
