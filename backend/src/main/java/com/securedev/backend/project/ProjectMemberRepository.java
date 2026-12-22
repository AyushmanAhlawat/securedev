package com.securedev.backend.project;

import com.securedev.backend.company.TenantRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/** Database access for ProjectMember. Used only by the project module's services. */
public interface ProjectMemberRepository extends TenantRepository<ProjectMember, Long> {

    Optional<ProjectMember> findByCompanyIdAndProjectMemberId(Long companyId, Long projectMemberId);

    @Query("""
            SELECT pm FROM ProjectMember pm
            WHERE pm.companyId = :companyId
              AND pm.sharedProject.sharedProjectId = :sharedProjectId
              AND pm.memberUserAccount.userAccountId = :userAccountId
            """)
    Optional<ProjectMember> findMembership(@Param("companyId") Long companyId,
                                           @Param("sharedProjectId") Long sharedProjectId,
                                           @Param("userAccountId") Long userAccountId);

    @Query("""
            SELECT pm FROM ProjectMember pm
            JOIN FETCH pm.memberUserAccount
            WHERE pm.companyId = :companyId AND pm.sharedProject.sharedProjectId = :sharedProjectId
            ORDER BY pm.createdAt
            """)
    List<ProjectMember> findAllMembersOfProject(@Param("companyId") Long companyId,
                                                @Param("sharedProjectId") Long sharedProjectId);

    @Query("""
            SELECT pm FROM ProjectMember pm
            JOIN FETCH pm.sharedProject
            WHERE pm.companyId = :companyId AND pm.memberUserAccount.userAccountId = :userAccountId
            ORDER BY pm.createdAt DESC
            """)
    List<ProjectMember> findAllMembershipsOfUser(@Param("companyId") Long companyId,
                                                 @Param("userAccountId") Long userAccountId);
}
