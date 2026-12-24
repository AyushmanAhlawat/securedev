package com.securedev.backend.testgate;

import com.securedev.backend.company.TenantRepository;

import java.util.Optional;

public interface ProjectTestSettingsRepository extends TenantRepository<ProjectTestSettings, Long> {

    Optional<ProjectTestSettings> findByCompanyIdAndSharedProjectId(Long companyId, Long sharedProjectId);
}
