package com.securedev.backend.auth;

import java.io.Serializable;

/** Session state: this user's password is checked but they have no authenticator yet (only enrolment allowed). */
public record AuthenticatorEnrolment(Long companyId, Long userAccountId) implements Serializable {
}
