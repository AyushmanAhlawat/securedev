package com.securedev.backend.user;

import com.securedev.backend.company.AllCompanies;
import com.securedev.backend.company.TenantRepository;

import java.util.List;
import java.util.Optional;

public interface UserAccountRepository extends TenantRepository<UserAccount, Long> {

    Optional<UserAccount> findByCompanyIdAndUserAccountId(Long companyId, Long userAccountId);

    Optional<UserAccount> findByCompanyIdAndGithubLoginIgnoreCase(Long companyId, String githubLogin);

    Optional<UserAccount> findByCompanyIdAndEmailIgnoreCase(Long companyId, String email);

    long countByCompanyId(Long companyId);

    /** Removed with the GitHub sign-in in Feature O2. */
    @AllCompanies("GitHub sign-in until O2: the GitHub account says which company's account signs in")
    List<UserAccount> findAllByGithubUserId(Long githubUserId);
}
