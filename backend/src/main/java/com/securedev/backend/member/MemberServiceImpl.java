package com.securedev.backend.member;

import org.springframework.context.ApplicationEventPublisher;
import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.access.RoleAssignment;
import com.securedev.backend.access.RoleService;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.auth.UserSessionRepository;
import com.securedev.backend.member.MemberResponses.ChangeRoleRequest;
import com.securedev.backend.member.MemberResponses.MemberResponse;
import com.securedev.backend.project.ProjectAccessPolicy;
import com.securedev.backend.project.ProjectMemberService;
import com.securedev.backend.user.CompanyRole;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import com.securedev.backend.user.UserAccountStatus;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.List;
import java.util.Set;

@Service
public class MemberServiceImpl implements MemberService {

    private final UserAccountRepository userAccountRepository;
    private final UserSessionRepository userSessionRepository;
    private final ProjectMemberService projectMemberService;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final PermissionService permissionService;
    private final RoleService roleService;
    private final CurrentUserProvider currentUserProvider;
    private final AuditService auditService;
    private final Clock clock;
    private final ApplicationEventPublisher applicationEventPublisher;

    public MemberServiceImpl(UserAccountRepository userAccountRepository, UserSessionRepository userSessionRepository,
                             ProjectMemberService projectMemberService, ProjectAccessPolicy projectAccessPolicy,
                             PermissionService permissionService, RoleService roleService,
                             CurrentUserProvider currentUserProvider, AuditService auditService,
                             ApplicationEventPublisher applicationEventPublisher) {
        this.applicationEventPublisher = applicationEventPublisher;
        this.userAccountRepository = userAccountRepository;
        this.userSessionRepository = userSessionRepository;
        this.projectMemberService = projectMemberService;
        this.projectAccessPolicy = projectAccessPolicy;
        this.permissionService = permissionService;
        this.roleService = roleService;
        this.currentUserProvider = currentUserProvider;
        this.auditService = auditService;
        this.clock = Clock.systemUTC();
    }

    @Override
    @Transactional(readOnly = true)
    public List<MemberResponse> listMembers() {
        UserAccount caller = currentUserProvider.getCurrentUserAccount();
        Set<Permission> callerPermissions = permissionService.permissionsOf(caller);
        if (!callerPermissions.contains(Permission.MEMBERS_MANAGE) && !callerPermissions.contains(Permission.MEMBERS_INVITE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role does not allow seeing the members");
        }
        return userAccountRepository.findAllByCompanyIdOrderByUserAccountIdAsc(caller.getCompanyId()).stream()
                .filter(member -> member.getUserStatus() != UserAccountStatus.REMOVED)
                .map(member -> toResponse(member, caller))
                .toList();
    }

    @Override
    @Transactional
    public MemberResponse changeRole(Long userAccountId, ChangeRoleRequest request) {
        UserAccount caller = permissionService.requirePermission(Permission.MEMBERS_MANAGE);
        UserAccount member = requireMember(caller, userAccountId);
        RoleAssignment oldRole = new RoleAssignment(member.getCompanyRole(), member.getCustomRoleId());
        RoleAssignment newRole = roleService.resolve(request == null ? null : request.role(),
                request == null ? null : request.customRoleId());
        requireMayManage(caller, member);
        roleService.requireMayGrant(caller, newRole);
        if (member.getCompanyRole() == CompanyRole.OWNER && newRole.companyRole() != CompanyRole.OWNER) {
            requireAnotherOwner(member);
        }
        String oldName = roleService.nameOf(oldRole);
        member.assignRole(newRole.companyRole(), newRole.customRoleId());
        applicationEventPublisher.publishEvent(new MemberAccessChangedEvent(member.getCompanyId(),
                member.getUserAccountId(), false));
        auditService.recordAuditEvent(AuditEventType.MEMBER_ROLE_CHANGED, caller.getUserAccountId(), null,
                "user #" + member.getUserAccountId() + ": " + oldName + " -> " + roleService.nameOf(newRole),
                member.getUserAccountId());
        return toResponse(member, caller);
    }

    @Override
    @Transactional
    public void removeMember(Long userAccountId) {
        UserAccount caller = permissionService.requirePermission(Permission.MEMBERS_MANAGE);
        UserAccount member = requireMember(caller, userAccountId);
        if (member.getUserAccountId().equals(caller.getUserAccountId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You can't remove yourself");
        }
        requireMayManage(caller, member);
        if (member.getCompanyRole() == CompanyRole.OWNER) {
            requireAnotherOwner(member);
        }
        int projectAccessCount = projectMemberService.revokeAllAccessOfUser(member.getUserAccountId());
        int sessionCount = userSessionRepository.revokeAllOfUser(member.getCompanyId(), member.getUserAccountId(),
                clock.instant());
        member.markRemoved();
        applicationEventPublisher.publishEvent(new MemberAccessChangedEvent(member.getCompanyId(),
                member.getUserAccountId(), true));
        auditService.recordAuditEvent(AuditEventType.MEMBER_REMOVED, caller.getUserAccountId(), null,
                "user #" + member.getUserAccountId() + ": " + projectAccessCount + " project access(es), "
                        + sessionCount + " session(s)", member.getUserAccountId());
    }

    /** Only owners manage owners; nobody manages someone whose role has permissions they lack. */
    private void requireMayManage(UserAccount caller, UserAccount member) {
        if (member.getCompanyRole() == CompanyRole.OWNER && !permissionService.isOwner(caller)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only owners can change or remove an owner");
        }
        if (!permissionService.mayGrant(caller, permissionService.permissionsOf(member))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "This member's role has permissions you don't have");
        }
    }

    private void requireAnotherOwner(UserAccount owner) {
        long activeOwners = userAccountRepository.countByCompanyIdAndCompanyRoleAndUserStatus(owner.getCompanyId(),
                CompanyRole.OWNER, UserAccountStatus.ACTIVE);
        if (activeOwners <= 1 && owner.isActive()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The company needs at least one owner. Make someone else an owner first.");
        }
    }

    private UserAccount requireMember(UserAccount caller, Long userAccountId) {
        return userAccountRepository.findByCompanyIdAndUserAccountId(caller.getCompanyId(), userAccountId)
                .filter(member -> member.getUserStatus() != UserAccountStatus.REMOVED)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Member not found"));
    }

    private MemberResponse toResponse(UserAccount member, UserAccount caller) {
        RoleAssignment role = new RoleAssignment(member.getCompanyRole(), member.getCustomRoleId());
        return new MemberResponse(member.getUserAccountId(), member.getDisplayName(), member.getEmail(),
                member.getGithubLogin(), member.getCompanyRole().name(), member.getCustomRoleId(),
                roleService.nameOf(role), member.getUserStatus().name(),
                member.hasConfirmedTotp() || member.getGithubLogin() != null ? member.getLastLoginAt() : null,
                projectAccessPolicy.listProjectAccessGrantsOfUser(member.getUserAccountId()).size(),
                member.getUserAccountId().equals(caller.getUserAccountId()));
    }
}
