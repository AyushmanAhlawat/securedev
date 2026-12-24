package com.securedev.backend.access;

import com.securedev.backend.member.MemberAccessChangedEvent;
import org.springframework.context.ApplicationEventPublisher;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.access.RoleResponses.CustomRoleRequest;
import com.securedev.backend.access.RoleResponses.PermissionResponse;
import com.securedev.backend.access.RoleResponses.RoleResponse;
import com.securedev.backend.access.RoleResponses.RolesResponse;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.invite.InviteRepository;
import com.securedev.backend.invite.InviteStatus;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class RoleServiceImpl implements RoleService {

    static final int MAX_ROLE_NAME_LENGTH = 60;
    static final String ESCALATION_MESSAGE = "You can't give a role with permissions you don't have yourself";
    private static final List<CompanyRole> BUILT_IN_ROLES =
            List.of(CompanyRole.OWNER, CompanyRole.ADMIN, CompanyRole.DEVELOPER, CompanyRole.VIEWER);
    private static final Map<CompanyRole, String> BUILT_IN_NAMES = Map.of(CompanyRole.OWNER, "Owner",
            CompanyRole.ADMIN, "Admin", CompanyRole.DEVELOPER, "Developer", CompanyRole.VIEWER, "Viewer");

    private final CustomRoleRepository customRoleRepository;
    private final UserAccountRepository userAccountRepository;
    private final InviteRepository inviteRepository;
    private final PermissionService permissionService;
    private final CurrentUserProvider currentUserProvider;
    private final AuditService auditService;
    private final Clock clock;
    private final CompanyContext companyContext;
    private final ApplicationEventPublisher applicationEventPublisher;

    public RoleServiceImpl(CustomRoleRepository customRoleRepository, UserAccountRepository userAccountRepository,
                           InviteRepository inviteRepository, PermissionService permissionService,
                           CurrentUserProvider currentUserProvider, AuditService auditService,
                           CompanyContext companyContext,
                           ApplicationEventPublisher applicationEventPublisher) {
        this.applicationEventPublisher = applicationEventPublisher;
        this.companyContext = companyContext;
        this.customRoleRepository = customRoleRepository;
        this.userAccountRepository = userAccountRepository;
        this.inviteRepository = inviteRepository;
        this.permissionService = permissionService;
        this.currentUserProvider = currentUserProvider;
        this.auditService = auditService;
        this.clock = Clock.systemUTC();
    }

    @Override
    @Transactional(readOnly = true)
    public RolesResponse listRoles() {
        UserAccount caller = currentUserProvider.getCurrentUserAccount();
        Set<Permission> callerPermissions = permissionService.permissionsOf(caller);
        if (!(callerPermissions.contains(Permission.ROLES_MANAGE) || callerPermissions.contains(Permission.MEMBERS_INVITE)
                || callerPermissions.contains(Permission.MEMBERS_MANAGE))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, PermissionServiceImpl.FORBIDDEN_MESSAGE);
        }
        List<UserAccount> members = userAccountRepository.findAllByCompanyIdOrderByUserAccountIdAsc(caller.getCompanyId())
                .stream().filter(member -> member.getUserStatus() != UserAccountStatus.REMOVED).toList();
        Map<String, Long> memberCounts = members.stream().collect(Collectors.groupingBy(
                member -> member.getCompanyRole() == CompanyRole.CUSTOM ? "custom:" + member.getCustomRoleId()
                        : member.getCompanyRole().name(), Collectors.counting()));
        List<RoleResponse> roles = new ArrayList<>();
        for (CompanyRole builtIn : BUILT_IN_ROLES) {
            RoleAssignment assignment = new RoleAssignment(builtIn, null);
            roles.add(new RoleResponse(builtIn.name(), null, BUILT_IN_NAMES.get(builtIn), true,
                    keysOf(BuiltInRoles.permissionsOf(builtIn)), memberCounts.getOrDefault(builtIn.name(), 0L),
                    mayGrant(caller, assignment), RoleRank.valueOf(builtIn.name()).name()));
        }
        for (CustomRole customRole : customRoleRepository.findAllByCompanyIdOrderByRoleNameAsc(caller.getCompanyId())) {
            roles.add(toResponse(customRole, caller,
                    memberCounts.getOrDefault("custom:" + customRole.getCustomRoleId(), 0L)));
        }
        List<PermissionResponse> permissions = Arrays.stream(Permission.values())
                .map(permission -> new PermissionResponse(permission.key(), permission.scope().name(),
                        permission.description()))
                .toList();
        return new RolesResponse(permissions, roles);
    }

    @Override
    @Transactional
    public RoleResponse createRole(CustomRoleRequest request) {
        UserAccount caller = permissionService.requirePermission(Permission.ROLES_MANAGE);
        String name = requireName(request, caller.getCompanyId(), null);
        Set<Permission> permissions = requirePermissions(request);
        requireSubset(caller, permissions);
        CustomRole newRole = new CustomRole(caller.getCompanyId(), name, permissions, caller.getUserAccountId(), clock.instant());
        newRole.rank(requireRank(caller, request));
        CustomRole customRole = customRoleRepository.save(newRole);
        auditService.recordAuditEvent(AuditEventType.ROLE_CREATED, caller.getUserAccountId(), null,
                name + ": " + permissions.size() + " permission(s)");
        return toResponse(customRole, caller, 0);
    }

    @Override
    @Transactional
    public RoleResponse updateRole(Long customRoleId, CustomRoleRequest request) {
        UserAccount caller = permissionService.requirePermission(Permission.ROLES_MANAGE);
        CustomRole customRole = requireCustomRole(caller.getCompanyId(), customRoleId);
        requireSubset(caller, customRole.permissions()); // nobody edits a role more powerful than themselves
        String name = requireName(request, caller.getCompanyId(), customRole);
        Set<Permission> permissions = requirePermissions(request);
        requireSubset(caller, permissions);
        customRole.change(name, permissions, clock.instant());
        if (request.rank() != null) {
            customRole.rank(requireRank(caller, request));
        }
        // Its members may have lost permissions (e.g. project.code.write): their sessions are checked after the commit.
        userAccountRepository.findAllByCompanyIdAndCustomRoleId(caller.getCompanyId(), customRoleId)
                .forEach(member -> applicationEventPublisher.publishEvent(
                        new MemberAccessChangedEvent(member.getCompanyId(), member.getUserAccountId(), false)));
        auditService.recordAuditEvent(AuditEventType.ROLE_UPDATED, caller.getUserAccountId(), null,
                name + ": " + permissions.size() + " permission(s)");
        return toResponse(customRole, caller, 0);
    }

    @Override
    @Transactional
    public void deleteRole(Long customRoleId) {
        UserAccount caller = permissionService.requirePermission(Permission.ROLES_MANAGE);
        CustomRole customRole = requireCustomRole(caller.getCompanyId(), customRoleId);
        requireSubset(caller, customRole.permissions());
        if (userAccountRepository.existsByCompanyIdAndCustomRoleIdAndUserStatusNot(caller.getCompanyId(),
                customRoleId, UserAccountStatus.REMOVED)
                || inviteRepository.existsByCompanyIdAndCustomRoleIdAndInviteStatus(caller.getCompanyId(),
                customRoleId, InviteStatus.PENDING)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Members or pending invites still use this role; give them another role first");
        }
        customRoleRepository.delete(customRole);
        auditService.recordAuditEvent(AuditEventType.ROLE_DELETED, caller.getUserAccountId(), null,
                customRole.getRoleName());
    }

    @Override
    @Transactional(readOnly = true)
    public RoleAssignment resolve(String role, Long customRoleId) {
        if (customRoleId != null && (role == null || role.isBlank() || CompanyRole.CUSTOM.name().equals(role))) {
            requireCustomRole(companyContext.requireCompanyId(), customRoleId);
            return new RoleAssignment(CompanyRole.CUSTOM, customRoleId);
        }
        CompanyRole builtIn = role == null ? null : Arrays.stream(CompanyRole.values())
                .filter(candidate -> candidate != CompanyRole.CUSTOM && candidate.name().equals(role))
                .findFirst().orElse(null);
        if (builtIn == null || customRoleId != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a role");
        }
        return new RoleAssignment(builtIn, null);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Permission> permissionsOf(RoleAssignment roleAssignment) {
        if (roleAssignment.companyRole() != CompanyRole.CUSTOM) {
            return BuiltInRoles.permissionsOf(roleAssignment.companyRole());
        }
        return requireCustomRole(companyContext.requireCompanyId(), roleAssignment.customRoleId()).permissions();
    }

    @Override
    @Transactional(readOnly = true)
    public String nameOf(RoleAssignment roleAssignment) {
        if (roleAssignment.companyRole() != CompanyRole.CUSTOM) {
            return BUILT_IN_NAMES.get(roleAssignment.companyRole());
        }
        return roleAssignment.customRoleId() == null ? "Removed role" : customRoleRepository
                .findByCompanyIdAndCustomRoleId(companyContext.requireCompanyId(), roleAssignment.customRoleId())
                .map(CustomRole::getRoleName).orElse("Removed role");
    }

    @Override
    public void requireMayGrant(UserAccount granter, RoleAssignment roleAssignment) {
        if (!mayGrant(granter, roleAssignment)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, roleAssignment.companyRole() == CompanyRole.OWNER
                    ? "Only owners can make someone an owner" : ESCALATION_MESSAGE);
        }
    }

    @Override
    public boolean mayGrant(UserAccount granter, RoleAssignment roleAssignment) {
        if (roleAssignment.companyRole() == CompanyRole.OWNER) {
            return permissionService.isOwner(granter);
        }
        return permissionService.mayGrant(granter, permissionsOf(roleAssignment));
    }

    /** Feature M: ADMIN/DEVELOPER/VIEWER, and not above the caller's own rank (no escalation). */
    private RoleRank requireRank(UserAccount caller, CustomRoleRequest request) {
        RoleRank rank;
        try {
            rank = RoleRank.customRank(request.rank());
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The rank must be ADMIN, DEVELOPER or VIEWER");
        }
        if (permissionService.rankOf(caller).isBelow(rank)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You cannot give a role a rank above your own");
        }
        return rank;
    }

    private RoleResponse toResponse(CustomRole customRole, UserAccount caller, long memberCount) {
        return new RoleResponse(CompanyRole.CUSTOM.name(), customRole.getCustomRoleId(), customRole.getRoleName(),
                false, keysOf(customRole.permissions()), memberCount,
                permissionService.mayGrant(caller, customRole.permissions()), customRole.rank().name());
    }

    private CustomRole requireCustomRole(Long companyId, Long customRoleId) {
        return customRoleRepository.findByCompanyIdAndCustomRoleId(companyId, customRoleId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Role not found"));
    }

    private String requireName(CustomRoleRequest request, Long companyId, CustomRole renamed) {
        String name = request == null || request.name() == null ? "" : request.name().strip();
        if (name.isEmpty() || name.length() > MAX_ROLE_NAME_LENGTH || name.chars().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Give the role a name of 1 to 60 characters");
        }
        boolean builtInName = BUILT_IN_NAMES.values().stream().anyMatch(builtIn -> builtIn.equalsIgnoreCase(name))
                || Arrays.stream(CompanyRole.values()).anyMatch(role -> role.name().equalsIgnoreCase(name));
        boolean sameAsBefore = renamed != null && renamed.getRoleName().equalsIgnoreCase(name);
        if (builtInName || (!sameAsBefore && customRoleRepository.existsByCompanyIdAndRoleNameIgnoreCase(companyId, name))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A role with that name already exists");
        }
        return name;
    }

    private static Set<Permission> requirePermissions(CustomRoleRequest request) {
        Set<Permission> permissions = EnumSet.noneOf(Permission.class);
        for (String key : request.permissions() == null ? List.<String>of() : request.permissions()) {
            permissions.add(Permission.fromKey(key).orElseThrow(() ->
                    new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown permission")));
        }
        return permissions;
    }

    private void requireSubset(UserAccount caller, Set<Permission> permissions) {
        if (!permissionService.mayGrant(caller, permissions)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, ESCALATION_MESSAGE);
        }
    }

    private static List<String> keysOf(Set<Permission> permissions) {
        return permissions.stream().map(Permission::key).sorted(String.CASE_INSENSITIVE_ORDER.thenComparing(
                Function.identity())).toList();
    }
}
