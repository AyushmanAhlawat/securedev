package com.securedev.backend.invite;

import com.securedev.backend.invite.InviteResponses.AcceptInviteRequest;
import com.securedev.backend.invite.InviteResponses.AcceptInviteResponse;
import com.securedev.backend.invite.InviteResponses.CreateInviteRequest;
import com.securedev.backend.invite.InviteResponses.InviteLookupResponse;
import com.securedev.backend.invite.InviteResponses.InviteResponse;
import jakarta.servlet.http.HttpServletRequest;

import java.util.List;

/**
 * Feature O3: invite people by email with a role and project access. The link carries a one-time token (7 days,
 * stored only as a keyed hash); accepting sets name + password, then the authenticator (same as sign-up).
 */
public interface InviteService {

    /** Needs members.invite, may only give a role the inviter may grant, and project.members.manage per project. */
    InviteResponse createInvite(CreateInviteRequest request, HttpServletRequest httpRequest);

    List<InviteResponse> listInvites();

    /** A new link (the old one stops) and 7 more days; at most once a minute. */
    InviteResponse resendInvite(Long inviteId);

    void revokeInvite(Long inviteId);

    /** Public: what the link is for. 404 unknown link; 410 expired, used or revoked (with a clear message). */
    InviteLookupResponse lookup(String token, HttpServletRequest httpRequest);

    /** Public: joins the company; the authenticator is set up next in this browser session. */
    AcceptInviteResponse accept(AcceptInviteRequest request, HttpServletRequest httpRequest);
}
