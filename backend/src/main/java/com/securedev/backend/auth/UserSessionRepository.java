package com.securedev.backend.auth;

import com.securedev.backend.company.TenantRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface UserSessionRepository extends TenantRepository<UserSession, String> {

    Optional<UserSession> findByCompanyIdAndUserSessionId(Long companyId, String userSessionId);

    List<UserSession> findAllByCompanyIdAndUserAccountIdAndRevokedAtIsNullOrderByLastSeenAtDesc(Long companyId,
                                                                                               Long userAccountId);

    @Modifying
    @Query("""
            UPDATE UserSession s SET s.revokedAt = :now
            WHERE s.companyId = :companyId AND s.userAccountId = :userAccountId AND s.revokedAt IS NULL
            """)
    int revokeAllOfUser(@Param("companyId") Long companyId, @Param("userAccountId") Long userAccountId,
                        @Param("now") Instant now);
}
