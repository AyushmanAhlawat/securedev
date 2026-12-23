package com.securedev.backend.packages;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.packages.dto.PackageRequestResponse;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectAccessPolicy;
import com.securedev.backend.user.UserAccountService;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class PackageRequestServiceImpl implements PackageRequestService {

    private static final int MAX_LISTED_REQUESTS = 500;

    private final ProjectAccessPolicy projectAccessPolicy;
    private final WorkspacePackageRequestRepository workspacePackageRequestRepository;
    private final UserAccountService userAccountService;
    private final CompanyContext companyContext;
    private final PermissionService permissionService;

    public PackageRequestServiceImpl(ProjectAccessPolicy projectAccessPolicy,
                                     WorkspacePackageRequestRepository workspacePackageRequestRepository,
                                     UserAccountService userAccountService,
                                     CompanyContext companyContext,
                                     PermissionService permissionService) {
        this.permissionService = permissionService;
        this.companyContext = companyContext;
        this.projectAccessPolicy = projectAccessPolicy;
        this.workspacePackageRequestRepository = workspacePackageRequestRepository;
        this.userAccountService = userAccountService;
    }

    @Override
    public List<PackageRequestResponse> listProjectPackageRequests(Long actingUserAccountId, Long sharedProjectId) {
        projectAccessPolicy.requireProjectMembership(actingUserAccountId, sharedProjectId);
        if (!permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId, Permission.AUDIT_VIEW)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role does not allow seeing package requests");
        }
        Map<Long, String> githubLoginsByUser = new HashMap<>();
        return workspacePackageRequestRepository
                .findByCompanyIdAndSharedProjectIdOrderByLastSeenAtDesc(companyContext.requireCompanyId(), sharedProjectId, PageRequest.of(0, MAX_LISTED_REQUESTS))
                .stream()
                .map(packageRequest -> new PackageRequestResponse(packageRequest.getWorkspaceId(),
                        githubLoginsByUser.computeIfAbsent(packageRequest.getUserAccountId(),
                                userAccountId -> userAccountService.getUserAccountById(companyContext.requireCompanyId(), userAccountId).getGithubLogin()),
                        packageRequest.getEcosystem().name(), packageRequest.getPackageName(),
                        packageRequest.getPackageVersion(), packageRequest.getRequestCount(),
                        packageRequest.getFirstSeenAt(), packageRequest.getLastSeenAt()))
                .toList();
    }
}
