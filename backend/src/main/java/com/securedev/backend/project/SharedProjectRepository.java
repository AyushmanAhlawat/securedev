package com.securedev.backend.project;

import com.securedev.backend.company.AllCompanies;
import com.securedev.backend.company.TenantRepository;

import java.util.List;
import java.util.Optional;

/** Database access for SharedProject. Used only by the project module's services. */
public interface SharedProjectRepository extends TenantRepository<SharedProject, Long> {

    Optional<SharedProject> findByCompanyIdAndSharedProjectId(Long companyId, Long sharedProjectId);

    boolean existsByCompanyIdAndGithubRepoOwnerIgnoreCaseAndGithubRepoNameIgnoreCase(
            Long companyId, String githubRepoOwner, String githubRepoName);

    Optional<SharedProject> findByCompanyIdAndGithubRepoOwnerIgnoreCaseAndGithubRepoNameIgnoreCase(
            Long companyId, String githubRepoOwner, String githubRepoName);

    List<SharedProject> findAllByCompanyIdAndGithubAppInstallationId(Long companyId, Long githubAppInstallationId);

    long countByCompanyId(Long companyId);

    List<SharedProject> findAllByCompanyIdOrderByGithubRepoOwnerAscGithubRepoNameAsc(Long companyId);
}
