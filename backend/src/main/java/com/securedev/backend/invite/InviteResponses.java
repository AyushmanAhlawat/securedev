package com.securedev.backend.invite;

import java.time.Instant;
import java.util.List;

/** Feature O3: invite requests and answers (never a token, except inside the email). */
public final class InviteResponses {

    private InviteResponses() {
    }

    /** @param access WHOLE or FOLDER (FOLDER needs folder) */
    public record ProjectAccessRequest(Long projectId, String access, String folder) {
    }

    /**
     * @param role          OWNER, ADMIN, DEVELOPER, VIEWER, or CUSTOM with customRoleId
     * @param userAccountId an existing INVITED account of the company (keeps its project access), optional
     */
    public record CreateInviteRequest(String email, String role, Long customRoleId, Long userAccountId,
                                      List<ProjectAccessRequest> projects) {
    }

    public record ProjectAccessResponse(Long projectId, String projectName, String folder) {
    }

    /** @param status PENDING, EXPIRED, ACCEPTED or REVOKED */
    public record InviteResponse(Long inviteId, String email, String role, Long customRoleId, String roleName,
                                 String status, boolean forExistingAccount, List<ProjectAccessResponse> projects,
                                 String invitedByName, Instant createdAt, Instant expiresAt, Instant lastSentAt,
                                 Instant acceptedAt) {
    }

    public record TokenRequest(String token) {
    }

    /** What the invite page shows before accepting: nothing else about the company. */
    public record InviteLookupResponse(String companyName, String companySlug, String invitedByName, String roleName,
                                       String email, boolean forExistingAccount) {
    }

    public record AcceptInviteRequest(String token, String name, String password) {
    }

    /** After accepting: the authenticator is set up next (POST /api/v1/auth/totp/enrol). */
    public record AcceptInviteResponse(String companyName, String companySlug) {
    }
}
