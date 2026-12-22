package com.securedev.backend.packages;

import com.securedev.backend.company.AllCompanies;
import com.securedev.backend.company.TenantRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Database access for WorkspacePackageRequest. Used only inside the packages module. */
public interface WorkspacePackageRequestRepository extends TenantRepository<WorkspacePackageRequest, Long> {

    Optional<WorkspacePackageRequest> findByCompanyIdAndWorkspaceIdAndEcosystemAndPackageNameAndPackageVersion(
            Long companyId, String workspaceId, PackageEcosystem ecosystem, String packageName, String packageVersion);

    List<WorkspacePackageRequest> findByCompanyIdAndSharedProjectIdOrderByLastSeenAtDesc(Long companyId,
                                                                                        Long sharedProjectId,
                                                                                        Pageable pageable);

    @AllCompanies("retention clean-up of old package requests")
    @Modifying
    @Transactional
    @Query("DELETE FROM WorkspacePackageRequest r WHERE r.lastSeenAt < :cutoff")
    int deleteLastSeenBefore(@Param("cutoff") Instant cutoff);
}
