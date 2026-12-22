package com.securedev.backend.user;

import java.util.Optional;

/**
 * Answers "who is making this request?".
 * Services depend on this interface, so the login mechanism
 * (HTTP session now, maybe JWT later) can change without touching them.
 */
public interface CurrentUserProvider {

    /**
     * @return id of the signed-in user
     * @throws org.springframework.web.server.ResponseStatusException 401 if nobody is signed in
     */
    Long getCurrentUserAccountId();

    /**
     * @return the signed-in user
     * @throws org.springframework.web.server.ResponseStatusException 401 if nobody is signed in
     */
    UserAccount getCurrentUserAccount();

    /**
     * Feature O1: the signed-in session's company (set at sign-in, never taken from the request).
     *
     * @throws org.springframework.web.server.ResponseStatusException 401 if nobody is signed in
     */
    Long getCurrentCompanyId();

    /** The session's company, or empty when nobody is signed in (never throws). */
    Optional<Long> findCurrentCompanyId();

    /** Called once after a successful sign-in to remember the user and their company in this session. */
    void signInCurrentUser(Long userAccountId, Long companyId);
}