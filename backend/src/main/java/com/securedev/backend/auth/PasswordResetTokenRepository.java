package com.securedev.backend.auth;

import com.securedev.backend.company.AllCompanies;
import com.securedev.backend.company.TenantRepository;

import java.util.Optional;

public interface PasswordResetTokenRepository extends TenantRepository<PasswordResetToken, Long> {

    /** The link carries only the token: its keyed hash (unique) says which company and user it is for. */
    @AllCompanies("password reset: the emailed link names no company; the token's hash finds it")
    Optional<PasswordResetToken> findByTokenHash(String tokenHash);
}
