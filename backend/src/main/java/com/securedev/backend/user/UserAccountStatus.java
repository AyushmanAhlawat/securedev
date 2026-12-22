package com.securedev.backend.user;

/** Feature O1: INVITED = has no password yet (accounts from GitHub sign-in before Feature O get one by invite link). */
public enum UserAccountStatus {
    INVITED,
    ACTIVE
}
