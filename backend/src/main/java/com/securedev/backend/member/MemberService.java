package com.securedev.backend.member;

import com.securedev.backend.member.MemberResponses.ChangeRoleRequest;
import com.securedev.backend.member.MemberResponses.MemberResponse;

import java.util.List;

/**
 * Feature O3: the company's members. Rules: no escalation (you give and take only roles within your own
 * permissions); only owners manage owners; there is always at least one owner.
 */
public interface MemberService {

    /** For members.manage or members.invite. */
    List<MemberResponse> listMembers();

    MemberResponse changeRole(Long userAccountId, ChangeRoleRequest request);

    /** Ends their sessions and project access; their workspaces stay for review; they can no longer sign in. */
    void removeMember(Long userAccountId);
}
