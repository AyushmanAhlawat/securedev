package com.securedev.backend.antileak;

import com.securedev.backend.company.TenantRepository;

import java.util.Optional;

/** Database access for ProjectAntiLeakSettings. Used only inside the antileak package. */
public interface ProjectAntiLeakSettingsRepository extends TenantRepository<ProjectAntiLeakSettings, Long> {

    Optional<ProjectAntiLeakSettings> findByCompanyIdAndSharedProjectId(Long companyId, Long sharedProjectId);
}
