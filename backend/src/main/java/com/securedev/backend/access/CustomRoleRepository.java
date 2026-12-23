package com.securedev.backend.access;

import com.securedev.backend.company.TenantRepository;

import java.util.List;
import java.util.Optional;

public interface CustomRoleRepository extends TenantRepository<CustomRole, Long> {

    List<CustomRole> findAllByCompanyIdOrderByRoleNameAsc(Long companyId);

    Optional<CustomRole> findByCompanyIdAndCustomRoleId(Long companyId, Long customRoleId);

    boolean existsByCompanyIdAndRoleNameIgnoreCase(Long companyId, String roleName);
}
