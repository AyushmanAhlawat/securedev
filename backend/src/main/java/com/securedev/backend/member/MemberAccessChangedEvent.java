package com.securedev.backend.member;

/**
 * Feature O3 (O3-G4): a member was removed or their role changed (or their custom role's permissions did). After the
 * commit, their open terminals, previews and containers are checked against what they may still do.
 */
public record MemberAccessChangedEvent(Long companyId, Long userAccountId, boolean removed) {
}
