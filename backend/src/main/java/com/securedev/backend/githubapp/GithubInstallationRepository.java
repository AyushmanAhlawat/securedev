package com.securedev.backend.githubapp;

import com.securedev.backend.company.AllCompanies;
import com.securedev.backend.company.TenantRepository;

import java.util.List;
import java.util.Optional;

public interface GithubInstallationRepository extends TenantRepository<GithubInstallation, Long> {

    List<GithubInstallation> findAllByCompanyIdAndInstallationStatus(Long companyId,
                                                                    GithubInstallationStatus installationStatus);

    List<GithubInstallation> findAllByCompanyIdOrderByLinkedAtAsc(Long companyId);

    boolean existsByCompanyIdAndInstallationStatus(Long companyId, GithubInstallationStatus installationStatus);

    Optional<GithubInstallation> findByCompanyIdAndGithubInstallationId(Long companyId, Long githubInstallationId);

    /** The installation id alone says which company it belongs to (webhooks; "already linked elsewhere" → 409). */
    @AllCompanies("GitHub webhooks and the install callback: the installation id names its company")
    Optional<GithubInstallation> findByGithubInstallationId(Long githubInstallationId);
}
