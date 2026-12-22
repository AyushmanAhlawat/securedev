package com.securedev.backend.project;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.project.dto.InviteProjectMemberRequest;
import com.securedev.backend.project.dto.ProjectMemberResponse;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.workspace.WorkspaceDeletionService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class ProjectMemberServiceImpl implements ProjectMemberService {

    private static final int MAX_SHARED_FOLDER_PATH_LENGTH = 500;

    private final ProjectMemberRepository projectMemberRepository;
    private final UserAccountService userAccountService;
    private final AuditService auditService;
    private final WorkspaceDeletionService workspaceDeletionService;
    private final CompanyContext companyContext;

    public ProjectMemberServiceImpl(ProjectMemberRepository projectMemberRepository,
                                    UserAccountService userAccountService,
                                    AuditService auditService,
                                    WorkspaceDeletionService workspaceDeletionService,
                                    CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.projectMemberRepository = projectMemberRepository;
        this.userAccountService = userAccountService;
        this.auditService = auditService;
        this.workspaceDeletionService = workspaceDeletionService;
    }

    @Override
    @Transactional
    public ProjectMemberResponse inviteProjectMember(Long actingUserAccountId, Long sharedProjectId,
                                                     InviteProjectMemberRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        ProjectMember ownerProjectMember = requireOwnerMembership(actingUserAccountId, sharedProjectId);

        UserAccount invitedUserAccount = userAccountService.findUserAccountByGithubLogin(companyContext.requireCompanyId(), request.githubLogin())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No SecureDev user with that GitHub login. Ask them to sign in to SecureDev once."));

        if (invitedUserAccount.getUserAccountId().equals(actingUserAccountId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You already own this project");
        }
        if (projectMemberRepository.findMembership(companyContext.requireCompanyId(), sharedProjectId, invitedUserAccount.getUserAccountId()).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This user is already a member");
        }

        String normalizedSharedFolderPath = normalizeSharedFolderPath(request.sharedFolderPath());

        ProjectMember savedProjectMember = projectMemberRepository.save(new ProjectMember(
                ownerProjectMember.getSharedProject(),
                invitedUserAccount,
                ProjectMemberRole.MEMBER,
                normalizedSharedFolderPath,
                ownerProjectMember.getMemberUserAccount()));

        auditService.recordAuditEvent(AuditEventType.PROJECT_MEMBER_INVITED, actingUserAccountId, sharedProjectId,
                invitedUserAccount.getGithubLogin() + " -> "
                        + (normalizedSharedFolderPath == null ? "whole project" : normalizedSharedFolderPath));

        return toProjectMemberResponse(savedProjectMember);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProjectMemberResponse> listProjectMembers(Long actingUserAccountId, Long sharedProjectId) {
        requireOwnerMembership(actingUserAccountId, sharedProjectId);
        return projectMemberRepository.findAllMembersOfProject(companyContext.requireCompanyId(), sharedProjectId)
                .stream()
                .map(this::toProjectMemberResponse)
                .toList();
    }

    @Override
    @Transactional
    public void removeProjectMember(Long actingUserAccountId, Long sharedProjectId, Long projectMemberId) {
        requireOwnerMembership(actingUserAccountId, sharedProjectId);

        ProjectMember projectMemberToRemove = projectMemberRepository.findByCompanyIdAndProjectMemberId(companyContext.requireCompanyId(), projectMemberId)
                // Must belong to THIS project, otherwise an owner of project A could remove members of B.
                .filter(member -> member.getSharedProject().getSharedProjectId().equals(sharedProjectId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Member not found"));

        if (projectMemberToRemove.isOwner()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The project owner cannot be removed");
        }
        projectMemberRepository.delete(projectMemberToRemove);
        // Their copy of the code goes too (after commit); branches already pushed stay on GitHub,
        // and workspace_branches rows stay for the audit trail.
        workspaceDeletionService.deleteWorkspacesOfMember(sharedProjectId,
                projectMemberToRemove.getMemberUserAccount().getUserAccountId(), actingUserAccountId);

        auditService.recordAuditEvent(AuditEventType.PROJECT_MEMBER_REMOVED, actingUserAccountId, sharedProjectId,
                projectMemberToRemove.getMemberUserAccount().getGithubLogin());
    }

    /** 404 if no access at all (hides the project), 403 if MEMBER but not OWNER. */
    private ProjectMember requireOwnerMembership(Long actingUserAccountId, Long sharedProjectId) {
        ProjectMember actingProjectMember = projectMemberRepository
                .findMembership(companyContext.requireCompanyId(), sharedProjectId, actingUserAccountId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
        if (!actingProjectMember.isOwner()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the project owner can manage members");
        }
        return actingProjectMember;
    }

    /**
     * "/src//payments/" → "src/payments"; blank → null (whole project).
     * Rejects "..", ".", ".git" and control characters so a share can never point outside the repo.
     */
    static String normalizeSharedFolderPath(String rawSharedFolderPath) {
        if (rawSharedFolderPath == null || rawSharedFolderPath.isBlank()) {
            return null;
        }
        String[] pathSegments = rawSharedFolderPath.trim().replace('\\', '/').split("/");
        StringBuilder normalizedPath = new StringBuilder();
        for (String pathSegment : pathSegments) {
            if (pathSegment.isEmpty()) {
                continue; // collapses "//" and leading/trailing "/"
            }
            if (pathSegment.equals(".") || pathSegment.equals("..") || pathSegment.equalsIgnoreCase(".git")
                    || pathSegment.chars().anyMatch(Character::isISOControl)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid sharedFolderPath");
            }
            if (!normalizedPath.isEmpty()) {
                normalizedPath.append('/');
            }
            normalizedPath.append(pathSegment);
        }
        if (normalizedPath.isEmpty()) {
            return null; // input was just "/" → whole project
        }
        if (normalizedPath.length() > MAX_SHARED_FOLDER_PATH_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "sharedFolderPath is too long");
        }
        return normalizedPath.toString();
    }

    private ProjectMemberResponse toProjectMemberResponse(ProjectMember projectMember) {
        UserAccount memberUserAccount = projectMember.getMemberUserAccount();
        return new ProjectMemberResponse(
                projectMember.getProjectMemberId(),
                memberUserAccount.getGithubLogin(),
                memberUserAccount.getDisplayName(),
                projectMember.getProjectMemberRole(),
                projectMember.getSharedFolderPath(),
                projectMember.getCreatedAt());
    }
}