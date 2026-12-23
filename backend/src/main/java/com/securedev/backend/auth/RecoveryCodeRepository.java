package com.securedev.backend.auth;

import com.securedev.backend.company.TenantRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface RecoveryCodeRepository extends TenantRepository<RecoveryCode, Long> {

    List<RecoveryCode> findAllByCompanyIdAndUserAccountIdAndUsedAtIsNull(Long companyId, Long userAccountId);

    @Modifying
    @Query("DELETE FROM RecoveryCode r WHERE r.companyId = :companyId AND r.userAccountId = :userAccountId")
    int deleteAllOfUser(@Param("companyId") Long companyId, @Param("userAccountId") Long userAccountId);
}
