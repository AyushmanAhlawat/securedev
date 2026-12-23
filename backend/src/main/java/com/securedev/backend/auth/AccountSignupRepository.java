package com.securedev.backend.auth;

import org.springframework.data.jpa.repository.JpaRepository;

/** Sign-ups have no company yet (not tenant data): found by the id kept in the signer's own session. */
public interface AccountSignupRepository extends JpaRepository<AccountSignup, Long> {
}
