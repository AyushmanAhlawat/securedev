package com.securedev.backend.project;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.project.dto.InviteProjectMemberRequest;
import com.securedev.backend.project.dto.ProjectMemberResponse;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.user.UserAccountStatus;
import com.securedev.backend.workspace.WorkspaceDeletionService;
import com.securedev.backend.workspace.WorkspaceService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class ProjectMemberServiceImpl implements ProjectMemberService {

    private static final int MAX_SHARED_FOLDER_PATH_LENGTH = 500;

    private final ProjectMemberRepository projectMemberRepository;
    private final SharedProjectRepository sharedProjectRepository;
    private final UserAccountService userAccountService;
    private final AuditService auditService;
    private final WorkspaceDeletionService workspaceDeletionService;
    private final WorkspaceService workspaceService;
    private final PermissionService permissionService;
    private final CompanyContext companyContext;

    public ProjectMemberServiceImpl(ProjectMemberRepository projectMemberRepository,
                                    SharedProjectRepository sharedProjectRepository,
                                    UserAccountService userAccountService,
                                    AuditService auditService,
                                    WorkspaceDeletionService workspaceDeletionService,
                                    WorkspaceService workspaceService,
                                    PermissionService permissionService,
                                    CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.projectMemberRepository = projectMemberRepository;
        this.sharedProjectRepository = sharedProjectRepository;
        this.userAccountService = userAccountService;
        this.auditService = auditService;
        this.workspaceDeletionService = workspaceDeletionService;
        this.workspaceService = workspaceService;
        this.permissionService = permissionService;
    }

    @Override
    @Transactional
    public ProjectMemberResponse inviteProjectMember(Long actingUserAccountId, Long sharedProjectId,
                                                     InviteProjectMemberRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        SharedProject sharedProject = requireMemberManager(actingUserAccountId, sharedProjectId);
        Long companyId = companyContext.requireCompanyId();

        UserAccount invitedUserAccount = (request.userAccountId() != null
                ? java.util.Optional.of(userAccountService.getUserAccountById(companyId, request.userAccountId()))
                : userAccountService.findUserAccountByGithubLogin(companyId, request.githubLogin()))
                .filter(userAccount -> userAccount.getUserStatus() != UserAccountStatus.REMOVED)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No member of your company with that account. Invite them to the company first."));

        if (projectMemberRepository.findMembership(companyId, sharedProjectId, invitedUserAccount.getUserAccountId()).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This user is already a member");
        }

        String normalizedSharedFolderPath = normalizeSharedFolderPath(request.sharedFolderPath());
        UserAccount actingUserAccount = userAccountService.getUserAccountById(companyId, actingUserAccountId);

        ProjectMember savedProjectMember = projectMemberRepository.save(new ProjectMember(
                sharedProject, invitedUserAccount, ProjectMemberRole.MEMBER, normalizedSharedFolderPath,
                actingUserAccount));

        auditService.recordAuditEvent(AuditEventType.PROJECT_MEMBER_INVITED, actingUserAccountId, sharedProjectId,
                memberLabel(invitedUserAccount) + " -> "
                        + (normalizedSharedFolderPath == null ? "whole project" : normalizedSharedFolderPath),
                invitedUserAccount.getUserAccountId());

        return toProjectMemberResponse(savedProjectMember);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProjectMemberResponse> listProjectMembers(Long actingUserAccountId, Long sharedProjectId) {
        requireMemberManager(actingUserAccountId, sharedProjectId);
        return projectMemberRepository.findAllMembersOfProject(companyContext.requireCompanyId(), sharedProjectId)
                .stream()
                .map(this::toProjectMemberResponse)
                .toList();
    }

    @Override
    @Transactional
    public void removeProjectMember(Long actingUserAccountId, Long sharedProjectId, Long projectMemberId) {
        requireMemberManager(actingUserAccountId, sharedProjectId);
        ProjectMember projectMemberToRemove = requireMemberOfProject(sharedProjectId, projectMemberId);

        if (projectMemberToRemove.isOwner()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The project owner cannot be removed");
        }
        projectMemberRepository.delete(projectMemberToRemove);
        // Their copy of the code goes too (after commit); branches already pushed stay on GitHub,
        // and workspace_branches rows stay for the audit trail.
        workspaceDeletionService.deleteWorkspacesOfMember(sharedProjectId,
                projectMemberToRemove.getMemberUserAccount().getUserAccountId(), actingUserAccountId);

        auditService.recordAuditEvent(AuditEventType.PROJECT_MEMBER_REMOVED, actingUserAccountId, sharedProjectId,
                memberLabel(projectMemberToRemove.getMemberUserAccount()),
                projectMemberToRemove.getMemberUserAccount().getUserAccountId());
    }

    @Override
    @Transactional
    public ProjectMemberResponse changeProjectMemberFolder(Long actingUserAccountId, Long sharedProjectId,
                                                           Long projectMemberId, String sharedFolderPath) {
        requireMemberManager(actingUserAccountId, sharedProjectId);
        ProjectMember projectMember = requireMemberOfProject(sharedProjectId, projectMemberId);
        if (projectMember.isOwner()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The project owner always has the whole project");
        }
        String normalizedSharedFolderPath = normalizeSharedFolderPath(sharedFolderPath);
        if (workspaceService.hasWorkspaceInProject(sharedProjectId,
                projectMember.getMemberUserAccount().getUserAccountId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "They already have a workspace with the current "
                    + "access. Remove their access and add it again with the new folder (their workspace is deleted).");
        }
        projectMember.changeSharedFolder(normalizedSharedFolderPath);
        auditService.recordAuditEvent(AuditEventType.PROJECT_MEMBER_FOLDER_CHANGED, actingUserAccountId,
                sharedProjectId, memberLabel(projectMember.getMemberUserAccount()) + " -> "
                        + (normalizedSharedFolderPath == null ? "whole project" : normalizedSharedFolderPath),
                projectMember.getMemberUserAccount().getUserAccountId());
        return toProjectMemberResponse(projectMember);
    }

    @Override
    @Transactional
    public void grantFromInvite(Long sharedProjectId, UserAccount memberUserAccount, String sharedFolderPath,
                                Long invitedByUserAccountId) {
        Long companyId = companyContext.requireCompanyId();
        if (projectMemberRepository.findMembership(companyId, sharedProjectId, memberUserAccount.getUserAccountId())
                .isPresent()) {
            return; // existing access (e.g. an INVITED account's projects) is kept as it is
        }
        sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).ifPresent(project -> {
            UserAccount invitedBy = userAccountService.getUserAccountById(companyId, invitedByUserAccountId);
            projectMemberRepository.save(new ProjectMember(project, memberUserAccount, ProjectMemberRole.MEMBER,
                    sharedFolderPath, invitedBy));
            auditService.recordAuditEvent(AuditEventType.PROJECT_MEMBER_INVITED, invitedByUserAccountId,
                    sharedProjectId, memberLabel(memberUserAccount) + " -> "
                            + (sharedFolderPath == null ? "whole project" : sharedFolderPath) + " (invite)",
                    memberUserAccount.getUserAccountId());
        });
    }

    @Override
    public String normalizeFolder(String rawSharedFolderPath) {
        return normalizeSharedFolderPath(rawSharedFolderPath);
    }

    @Override
    @Transactional
    public int revokeAllAccessOfUser(Long userAccountId) {
        List<ProjectMember> memberships = projectMemberRepository.findAllMembershipsOfUser(
                companyContext.requireCompanyId(), userAccountId);
        if (memberships.stream().anyMatch(ProjectMember::isOwner)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This member owns a project they connected; projects cannot be handed over yet");
        }
        memberships.forEach(projectMemberRepository::delete);
        return memberships.size();
    }

    /** 404 without access to the project (it is not revealed), 403 without project.members.manage. */
    private SharedProject requireMemberManager(Long actingUserAccountId, Long sharedProjectId) {
        permissionService.requireProjectPermission(actingUserAccountId, sharedProjectId,
                Permission.PROJECT_MEMBERS_MANAGE);
        return sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(),
                        sharedProjectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
    }

    private ProjectMember requireMemberOfProject(Long sharedProjectId, Long projectMemberId) {
        return projectMemberRepository.findByCompanyIdAndProjectMemberId(companyContext.requireCompanyId(), projectMemberId)
                // Must belong to THIS project, otherwise a manager of project A could change members of B.
                .filter(member -> member.getSharedProject().getSharedProjectId().equals(sharedProjectId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Member not found"));
    }

    /** For audits: the GitHub login, else "user #id" (invited accounts may have no GitHub login; never emails). */
    private static String memberLabel(UserAccount userAccount) {
        return userAccount.getGithubLogin() != null ? userAccount.getGithubLogin()
                : "user #" + userAccount.getUserAccountId();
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
                memberUserAccount.getUserAccountId(),
                memberUserAccount.getGithubLogin(),
                memberUserAccount.getDisplayName(),
                projectMember.getProjectMemberRole(),
                projectMember.getSharedFolderPath(),
                projectMember.getCreatedAt());
    }
}