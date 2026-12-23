package com.securedev.backend.editor;

import com.securedev.backend.company.TenantRepository;

import java.util.Optional;

public interface EditorSettingsRepository extends TenantRepository<EditorSettings, Long> {

    Optional<EditorSettings> findByCompanyIdAndUserAccountId(Long companyId, Long userAccountId);
}
