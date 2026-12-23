package com.securedev.backend.user;

/**
 * Feature O1: INVITED = has no password yet (accounts from GitHub sign-in before Feature O get one by invite link).
 * Feature O3: REMOVED = taken out of the company; cannot sign in; the row stays for the audit trail.
 */
public enum UserAccountStatus {
    INVITED,
    ACTIVE,
    REMOVED
}
