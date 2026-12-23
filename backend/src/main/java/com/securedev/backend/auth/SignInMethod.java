package com.securedev.backend.auth;

public enum SignInMethod {
    PASSWORD,
    /** Until O3 removes it: GitHub sign-in for accounts from before Feature O. */
    GITHUB_LEGACY
}
