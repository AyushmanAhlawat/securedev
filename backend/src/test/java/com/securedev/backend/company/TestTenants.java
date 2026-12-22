package com.securedev.backend.company;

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

    public UserAccount user(Long companyId, Long githubUserId, String githubLogin, String displayName) {
        return userAccountRepository.save(new UserAccount(companyId, githubUserId, githubLogin, displayName));
    }
}
