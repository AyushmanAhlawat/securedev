package com.securedev.backend.company;

import com.securedev.backend.user.CompanyRole;

import com.securedev.backend.githubapp.GithubInstallation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;

import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;

import java.util.List;

/** Feature O1, Spring tests: a fresh company per test, and users in it (accounts are no longer created at sign-in). */
@Component
public class TestTenants {

    private final CompanyRepository companyRepository;
    private final UserAccountRepository userAccountRepository;
    private final EntityManager entityManager;

    public TestTenants(CompanyRepository companyRepository, UserAccountRepository userAccountRepository,
                       EntityManager entityManager) {
        this.companyRepository = companyRepository;
        this.userAccountRepository = userAccountRepository;
        this.entityManager = entityManager;
    }

    public Long newCompanyId() {
        return TestCompanies.create(companyRepository).getCompanyId();
    }

    /** Every row of a table, whatever its company (tenant repositories have no findAll on purpose). */
    public <T> List<T> allRows(Class<T> entityType) {
        return entityManager.createQuery("SELECT e FROM " + entityType.getSimpleName() + " e", entityType)
                .getResultList();
    }

    /**
     * Feature O4: the GitHub App installation id a test's mocked GitHub returns is linked to this company (moved from
     * the previous test's company, so ids like 1 can be reused).
     */
    @Transactional
    public void linkGithubInstallation(Long companyId, Long githubInstallationId) {
        entityManager.createQuery("DELETE FROM GithubInstallation i WHERE i.githubInstallationId = :id")
                .setParameter("id", githubInstallationId).executeUpdate();
        entityManager.persist(new GithubInstallation(githubInstallationId, companyId, "test-owner", null,
                Instant.now()));
    }

    /** Feature O3: a company OWNER (e.g. the person who connects the test's projects). */
    public UserAccount owner(Long companyId, Long githubUserId, String githubLogin, String displayName) {
        UserAccount owner = new UserAccount(companyId, githubUserId, githubLogin, displayName);
        owner.assignRole(CompanyRole.OWNER, null);
        return userAccountRepository.save(owner);
    }

    public UserAccount user(Long companyId, Long githubUserId, String githubLogin, String displayName) {
        return userAccountRepository.save(new UserAccount(companyId, githubUserId, githubLogin, displayName));
    }
}
