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

    /** Feature O3 (authenticator set-up): the row, locked until the transaction ends (one enrolment at a time). */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query(
            "SELECT u FROM UserAccount u WHERE u.companyId = :companyId AND u.userAccountId = :userAccountId")
    Optional<UserAccount> lockByCompanyIdAndUserAccountId(
            @org.springframework.data.repository.query.Param("companyId") Long companyId,
            @org.springframework.data.repository.query.Param("userAccountId") Long userAccountId);

    /** Feature O3: members who are not REMOVED (onboarding: is the owner still alone?). */
    long countByCompanyIdAndUserStatusNot(Long companyId, UserAccountStatus userStatus);

    List<UserAccount> findAllByCompanyIdOrderByUserAccountIdAsc(Long companyId);

    /** Feature M: a page's senders/recipients in one query. */
    List<UserAccount> findAllByCompanyIdAndUserAccountIdIn(Long companyId, java.util.Collection<Long> userAccountIds);

    /** Feature O3: "always at least one OWNER". */
    long countByCompanyIdAndCompanyRoleAndUserStatus(Long companyId, CompanyRole companyRole,
                                                     UserAccountStatus userStatus);

    List<UserAccount> findAllByCompanyIdAndCustomRoleId(Long companyId, Long customRoleId);

    boolean existsByCompanyIdAndCustomRoleIdAndUserStatusNot(Long companyId, Long customRoleId,
                                                             UserAccountStatus userStatus);

    /** Removed with the GitHub sign-in in Feature O2. */
    @AllCompanies("GitHub sign-in until O2: the GitHub account says which company's account signs in")
    List<UserAccount> findAllByGithubUserId(Long githubUserId);

    Optional<UserAccount> findByCompanyIdAndGithubUserId(Long companyId, Long githubUserId);
}
