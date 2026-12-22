package com.securedev.backend.git;

import com.securedev.backend.company.TenantRepository;

import java.util.Optional;

/** Database access for WorkspaceBranch (branches created through SecureDev). */
public interface WorkspaceBranchRepository extends TenantRepository<WorkspaceBranch, Long> {

    Optional<WorkspaceBranch> findByCompanyIdAndSharedProjectIdAndBranchName(Long companyId, Long sharedProjectId,
                                                                             String branchName);

    boolean existsByCompanyIdAndSharedProjectIdAndBranchName(Long companyId, Long sharedProjectId, String branchName);
}
