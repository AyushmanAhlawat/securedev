package com.securedev.backend.project;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;

import com.securedev.backend.company.CompanyContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Component
public class ProjectAccessPolicyImpl implements ProjectAccessPolicy {

    static final String PROJECT_DISABLED_MESSAGE = "This project's GitHub access was removed by the owner";

    private final ProjectMemberRepository projectMemberRepository;
    private final ProjectBuildFilesRepository projectBuildFilesRepository;
    private final CompanyContext companyContext;
    private final PermissionService permissionService;

    public ProjectAccessPolicyImpl(ProjectMemberRepository projectMemberRepository,
                                   ProjectBuildFilesRepository projectBuildFilesRepository,
                                   CompanyContext companyContext, PermissionService permissionService) {
        this.permissionService = permissionService;
        this.companyContext = companyContext;
        this.projectMemberRepository = projectMemberRepository;
        this.projectBuildFilesRepository = projectBuildFilesRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectAccessGrant requireProjectAccess(Long userAccountId, Long sharedProjectId) {
        ProjectMember projectMember = requireMembership(userAccountId, sharedProjectId);
        // Checked AFTER membership, so non-members still get 404 and learn nothing about the project.
        if (!projectMember.getSharedProject().isActive()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, PROJECT_DISABLED_MESSAGE);
        }
        return toProjectAccessGrant(projectMember);
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectAccessGrant requireProjectMembership(Long userAccountId, Long sharedProjectId) {
        return toProjectAccessGrant(requireMembership(userAccountId, sharedProjectId));
    }

    private ProjectMember requireMembership(Long userAccountId, Long sharedProjectId) {
        return projectMemberRepository.findMembership(companyContext.requireCompanyId(), sharedProjectId, userAccountId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
    }

    /** Folder members also get the project's build files as read-only names (one extra query, folder members only). */
    private ProjectAccessGrant toProjectAccessGrant(ProjectMember projectMember) {
        Long sharedProjectId = projectMember.getSharedProject().getSharedProjectId();
        Long userAccountId = projectMember.getMemberUserAccount().getUserAccountId();
        List<String> readOnlyFileNames = projectMember.getSharedFolderPath() == null
                ? List.of()
                : projectBuildFilesRepository.findByCompanyIdAndSharedProjectId(projectMember.getCompanyId(), sharedProjectId)
                        .map(ProjectBuildFiles::getFileNames)
                        .orElse(List.of());
        return new ProjectAccessGrant(
                sharedProjectId,
                userAccountId,
                projectMember.getProjectMemberRole(),
                projectMember.getSharedFolderPath(),
                readOnlyFileNames,
                permissionService.hasProjectPermission(userAccountId, sharedProjectId, Permission.PROJECT_CODE_WRITE));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProjectAccessGrant> listProjectAccessGrantsOfUser(Long userAccountId) {
        return projectMemberRepository.findAllMembershipsOfUser(companyContext.requireCompanyId(), userAccountId).stream()
                .map(this::toProjectAccessGrant)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectAccessGrant requirePathAccess(Long userAccountId, Long sharedProjectId,
                                                String normalizedRelativePath) {
        ProjectAccessGrant projectAccessGrant = requireProjectAccess(userAccountId, sharedProjectId);
        if (!projectAccessGrant.allowsPath(normalizedRelativePath)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This path is not shared with you");
        }
        return projectAccessGrant;
    }
}