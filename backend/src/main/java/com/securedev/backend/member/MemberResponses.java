package com.securedev.backend.member;

import java.time.Instant;

/** Feature O3: the members API. */
public final class MemberResponses {

    private MemberResponses() {
    }

    /** @param status INVITED (no password yet) or ACTIVE; removed members are not listed */
    public record MemberResponse(Long userAccountId, String displayName, String email, String githubLogin,
                                 String role, Long customRoleId, String roleName, String status, Instant lastSignInAt,
                                 long projectCount, boolean you) {
    }

    public record ChangeRoleRequest(String role, Long customRoleId) {
    }
}
