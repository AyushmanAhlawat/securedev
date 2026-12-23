package com.securedev.backend.workspace;

import com.securedev.backend.company.AllCompanies;
import com.securedev.backend.company.TenantRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/** Database access for Workspace. Used only inside the workspace package. */
public interface WorkspaceRepository extends TenantRepository<Workspace, String> {

    Optional<Workspace> findByCompanyIdAndWorkspaceId(Long companyId, String workspaceId);

    boolean existsByCompanyIdAndWorkspaceId(Long companyId, String workspaceId);

    List<Workspace> findAllByCompanyId(Long companyId);

    @Query("""
            SELECT new com.securedev.backend.workspace.WorkspaceProjectCoordinates(
                w.workspaceId, p.sharedProjectId, p.githubRepoOwner, p.githubRepoName,
                p.defaultBranchName, p.githubAppInstallationId)
            FROM Workspace w JOIN w.sharedProject p
            WHERE w.companyId = :companyId AND w.workspaceId = :workspaceId
            """)
    Optional<WorkspaceProjectCoordinates> findWorkspaceProjectCoordinates(@Param("companyId") Long companyId,
                                                                          @Param("workspaceId") String workspaceId);

    @AllCompanies("start-up recovery: workspaces left CREATING by a stopped server")
    @Modifying
    @Query("UPDATE Workspace w SET w.status = :newStatus WHERE w.status = :currentStatus")
    int changeStatusOfAllWorkspaces(@Param("currentStatus") WorkspaceStatus currentStatus,
                                    @Param("newStatus") WorkspaceStatus newStatus);

    @AllCompanies("start-up jobs over every workspace in a status (folder migrations, recovery)")
    List<Workspace> findAllByStatus(WorkspaceStatus status);

    @Query("""
            SELECT w FROM Workspace w JOIN FETCH w.workspaceUserAccount
            WHERE w.companyId = :companyId
              AND w.sharedProject.sharedProjectId = :sharedProjectId AND w.status = :status
            """)
    List<Workspace> findAllInProjectWithStatus(@Param("companyId") Long companyId,
                                               @Param("sharedProjectId") Long sharedProjectId,
                                               @Param("status") WorkspaceStatus status);

    @Query("""
            SELECT w FROM Workspace w
            WHERE w.companyId = :companyId
              AND w.sharedProject.sharedProjectId = :sharedProjectId
              AND w.workspaceUserAccount.userAccountId = :userAccountId
            """)
    Optional<Workspace> findWorkspaceOfUserInProject(@Param("companyId") Long companyId,
                                                     @Param("sharedProjectId") Long sharedProjectId,
                                                     @Param("userAccountId") Long userAccountId);

    /** Feature O3: every workspace of one member (any status). */
    @Query("""
            SELECT w FROM Workspace w JOIN FETCH w.sharedProject
            WHERE w.companyId = :companyId AND w.workspaceUserAccount.userAccountId = :userAccountId
            """)
    List<Workspace> findAllOfUser(@Param("companyId") Long companyId, @Param("userAccountId") Long userAccountId);
}
