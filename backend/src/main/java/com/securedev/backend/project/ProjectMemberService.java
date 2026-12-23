package com.securedev.backend.project;

import com.securedev.backend.project.dto.InviteProjectMemberRequest;
import com.securedev.backend.project.dto.ProjectMemberResponse;

import com.securedev.backend.user.UserAccount;

import java.util.List;

/**
 * Who can access a project. Feature O3: managed by whoever holds project.members.manage there (the project OWNER, or
 * a role with that permission; PROJECTS_MANAGE for every project).
 */
public interface ProjectMemberService {

    /**
     * Gives a SecureDev user access to the whole project or one folder.
     *
     * @throws org.springframework.web.server.ResponseStatusException
     *         400 bad folder path or inviting yourself;
     *         403 caller lacks project.members.manage;
     *         404 project not found / caller has no access / invitee never signed in;
     *         409 invitee is already a member
     */
    ProjectMemberResponse inviteProjectMember(Long actingUserAccountId, Long sharedProjectId,
                                              InviteProjectMemberRequest request);

    /** Needs project.members.manage. */
    List<ProjectMemberResponse> listProjectMembers(Long actingUserAccountId, Long sharedProjectId);

    /**
     * Removes access immediately (their workspace in this project is deleted). The OWNER row cannot be removed.
     */
    void removeProjectMember(Long actingUserAccountId, Long sharedProjectId, Long projectMemberId);

    /**
     * Feature O3: whole project ↔ folder, or another folder. Only while the member has no workspace in this project
     * (409 otherwise: their workspace holds the old folder; remove and add them again).
     */
    ProjectMemberResponse changeProjectMemberFolder(Long actingUserAccountId, Long sharedProjectId,
                                                    Long projectMemberId, String sharedFolderPath);

    /**
     * Feature O3: access from an accepted invite (the invite was checked when it was sent). An existing membership
     * is kept as it is.
     */
    void grantFromInvite(Long sharedProjectId, UserAccount memberUserAccount, String sharedFolderPath,
                         Long invitedByUserAccountId);

    /** Feature O3: the folder rule of every share ("/src//x/" → "src/x"; blank → null = whole project). */
    String normalizeFolder(String rawSharedFolderPath);

    /** Feature O3: a member leaves the company: every project access goes; workspaces are kept for review. */
    int revokeAllAccessOfUser(Long userAccountId);
}