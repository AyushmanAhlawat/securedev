package com.securedev.backend.access;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.project.ProjectMember;
import com.securedev.backend.project.ProjectMemberRepository;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.CompanyRole;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import com.securedev.backend.user.UserAccountStatus;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

@Service
public class PermissionServiceImpl implements PermissionService {

    static final String FORBIDDEN_MESSAGE = "Your role does not allow this";

    private final CustomRoleRepository customRoleRepository;
    private final UserAccountRepository userAccountRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final SharedProjectRepository sharedProjectRepository;
    private final CurrentUserProvider currentUserProvider;
    private final CompanyContext companyContext;

    public PermissionServiceImpl(CustomRoleRepository customRoleRepository, UserAccountRepository userAccountRepository,
                                 ProjectMemberRepository projectMemberRepository,
                                 SharedProjectRepository sharedProjectRepository,
                                 CurrentUserProvider currentUserProvider, CompanyContext companyContext) {
        this.sharedProjectRepository = sharedProjectRepository;
        this.customRoleRepository = customRoleRepository;
        this.userAccountRepository = userAccountRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.currentUserProvider = currentUserProvider;
        this.companyContext = companyContext;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Permission> permissionsOf(UserAccount userAccount) {
        if (!isInCompany(userAccount)) {
            return EnumSet.noneOf(Permission.class);
        }
        if (userAccount.getCompanyRole() != CompanyRole.CUSTOM) {
            return BuiltInRoles.permissionsOf(userAccount.getCompanyRole());
        }
        return customRoleRepository.findByCompanyIdAndCustomRoleId(userAccount.getCompanyId(),
                        userAccount.getCustomRoleId())
                .map(CustomRole::permissions)
                .orElseGet(() -> EnumSet.noneOf(Permission.class));
    }

    @Override
    public boolean has(UserAccount userAccount, Permission permission) {
        return permissionsOf(userAccount).contains(permission);
    }

    @Override
    public UserAccount requirePermission(Permission permission) {
        UserAccount userAccount = currentUserProvider.getCurrentUserAccount();
        if (!has(userAccount, permission)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, FORBIDDEN_MESSAGE);
        }
        return userAccount;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasProjectPermission(Long userAccountId, Long sharedProjectId, Permission permission) {
        return projectDecision(userAccountId, sharedProjectId, permission) == Decision.ALLOWED;
    }

    @Override
    @Transactional(readOnly = true)
    public void requireProjectPermission(Long userAccountId, Long sharedProjectId, Permission permission) {
        switch (projectDecision(userAccountId, sharedProjectId, permission)) {
            case ALLOWED -> { }
            case NO_ACCESS -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found");
            case NOT_PERMITTED -> throw new ResponseStatusException(HttpStatus.FORBIDDEN, FORBIDDEN_MESSAGE);
        }
    }

    @Override
    public boolean mayGrant(UserAccount granter, Set<Permission> permissions) {
        return permissionsOf(granter).containsAll(permissions);
    }

    @Override
    public boolean isOwner(UserAccount userAccount) {
        return isInCompany(userAccount) && userAccount.getCompanyRole() == CompanyRole.OWNER;
    }

    @Override
    public RoleRank rankOf(UserAccount userAccount) {
        return switch (userAccount.getCompanyRole()) {
            case OWNER -> RoleRank.OWNER;
            case ADMIN -> RoleRank.ADMIN;
            case DEVELOPER -> RoleRank.DEVELOPER;
            case VIEWER -> RoleRank.VIEWER;
            case CUSTOM -> customRoleRepository.findByCompanyIdAndCustomRoleId(userAccount.getCompanyId(),
                    userAccount.getCustomRoleId()).map(CustomRole::rank).orElse(RoleRank.VIEWER);
        };
    }

    /** ACTIVE, or INVITED (pre-O accounts still signing in with GitHub until they accept their invite); not REMOVED. */
    private static boolean isInCompany(UserAccount userAccount) {
        return userAccount != null && userAccount.getUserStatus() != UserAccountStatus.REMOVED;
    }

    private enum Decision { ALLOWED, NO_ACCESS, NOT_PERMITTED }

    private Decision projectDecision(Long userAccountId, Long sharedProjectId, Permission permission) {
        Long companyId = companyContext.requireCompanyId();
        Optional<UserAccount> userAccount = userAccountRepository.findByCompanyIdAndUserAccountId(companyId,
                userAccountId).filter(PermissionServiceImpl::isInCompany);
        if (userAccount.isEmpty()) {
            return Decision.NO_ACCESS;
        }
        Set<Permission> rolePermissions = permissionsOf(userAccount.get());
        Optional<ProjectMember> membership = projectMemberRepository.findMembership(companyId, sharedProjectId,
                userAccountId);
        boolean managesAllProjects = rolePermissions.contains(Permission.PROJECTS_MANAGE);
        // O5-B1: projects.manage covers this company's projects only (never an id of another company or none).
        if (membership.isEmpty() && (!managesAllProjects
                || sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, sharedProjectId).isEmpty())) {
            return Decision.NO_ACCESS;
        }
        // The member who connected the project holds every project permission there.
        boolean projectOwner = membership.map(ProjectMember::isOwner).orElse(false);
        boolean allowed = rolePermissions.contains(permission) || managesAllProjects
                || (projectOwner && permission.scope() == Permission.Scope.PROJECT);
        return allowed ? Decision.ALLOWED : Decision.NOT_PERMITTED;
    }
}
