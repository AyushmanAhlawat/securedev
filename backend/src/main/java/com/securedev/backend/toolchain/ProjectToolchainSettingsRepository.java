package com.securedev.backend.toolchain;

import com.securedev.backend.company.TenantRepository;

import java.util.Optional;

/** Database access for ProjectToolchainSettings. Used only inside the toolchain package. */
public interface ProjectToolchainSettingsRepository extends TenantRepository<ProjectToolchainSettings, Long> {

    Optional<ProjectToolchainSettings> findByCompanyIdAndSharedProjectId(Long companyId, Long sharedProjectId);
}
