package com.securedev.backend.toolchain;

import com.securedev.backend.company.AllCompanies;
import com.securedev.backend.company.TenantRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/** Database access for ProjectToolchain. Used only inside the toolchain package. */
public interface ProjectToolchainRepository extends TenantRepository<ProjectToolchain, Long> {

    List<ProjectToolchain> findAllByCompanyIdAndSharedProjectIdAndStateOrderByToolName(Long companyId,
                                                                                       Long sharedProjectId,
                                                                                       ProjectToolchainState state);

    @Modifying
    @Query("""
            DELETE FROM ProjectToolchain t
            WHERE t.companyId = :companyId AND t.sharedProjectId = :sharedProjectId AND t.state = :state
            """)
    int deleteAllOfProjectInState(@Param("companyId") Long companyId,
                                  @Param("sharedProjectId") Long sharedProjectId,
                                  @Param("state") ProjectToolchainState state);

    @AllCompanies("toolchain store clean-up: the shared store keeps a version while any project uses it")
    boolean existsByToolNameAndExactVersionAndState(String toolName, String exactVersion, ProjectToolchainState state);
}
