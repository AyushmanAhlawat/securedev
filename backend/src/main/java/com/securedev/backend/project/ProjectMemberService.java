package com.securedev.backend.project;

import com.securedev.backend.project.dto.InviteProjectMemberRequest;
import com.securedev.backend.project.dto.ProjectMemberResponse;

import java.util.List;

/**
 * Who can access a project. Only the project's OWNER may invite or remove.
 */
public interface ProjectMemberService {

    /**
     * Gives a SecureDev user access to the whole project or one folder.
     *
     * @throws org.springframework.web.server.ResponseStatusException
     *         400 bad folder path or inviting yourself;
     *         403 caller is a MEMBER, not OWNER;
     *         404 project not found / caller has no access / invitee never signed in;
     *         409 invitee is already a member
     */
    ProjectMemberResponse inviteProjectMember(Long actingUserAccountId, Long sharedProjectId,
                                              InviteProjectMemberRequest request);

    /** OWNER only. */
    List<ProjectMemberResponse> listProjectMembers(Long actingUserAccountId, Long sharedProjectId);

    /**
     * Removes access immediately. OWNER only; the OWNER row itself cannot be removed.
     */
    void removeProjectMember(Long actingUserAccountId, Long sharedProjectId, Long projectMemberId);
}