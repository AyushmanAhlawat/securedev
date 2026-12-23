package com.securedev.backend.invite;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.access.RoleAssignment;
import com.securedev.backend.access.RoleService;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.auth.AuthProperties;
import com.securedev.backend.auth.AuthRateLimiter;
import com.securedev.backend.auth.AuthenticatorEnrolment;
import com.securedev.backend.auth.KeyedHasher;
import com.securedev.backend.auth.PasswordPolicy;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.company.Company;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.company.CompanyRepository;
import com.securedev.backend.email.EmailSender;
import com.securedev.backend.invite.InviteResponses.AcceptInviteRequest;
import com.securedev.backend.invite.InviteResponses.AcceptInviteResponse;
import com.securedev.backend.invite.InviteResponses.CreateInviteRequest;
import com.securedev.backend.invite.InviteResponses.InviteLookupResponse;
import com.securedev.backend.invite.InviteResponses.InviteResponse;
import com.securedev.backend.invite.InviteResponses.ProjectAccessRequest;
import com.securedev.backend.invite.InviteResponses.ProjectAccessResponse;
import com.securedev.backend.project.ProjectMemberService;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.user.CompanyRole;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import com.securedev.backend.user.UserAccountStatus;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class InviteServiceImpl implements InviteService {

    static final Duration TIME_TO_LIVE = Duration.ofDays(7);
    static final Duration RESEND_COOLDOWN = Duration.ofMinutes(1);
    static final String TOKEN_PURPOSE = "invite";
    static final int INVITES_PER_MINUTE_PER_COMPANY = 30;
    static final int LOOKUPS_PER_MINUTE_PER_IP = 30;
    static final int MAX_PROJECTS = 50;
    static final int MAX_NAME_LENGTH = 100;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]{1,189}\\.[^@\\s]{1,63}$");
    static final String UNKNOWN_LINK = "This invite link is not valid. Check that you copied the whole link.";
    static final String EXPIRED_LINK = "This invite expired. Ask the person who invited you for a new one.";
    static final String USED_LINK = "This invite was already used. Sign in instead.";
    static final String REVOKED_LINK = "This invite was withdrawn. Ask the person who invited you.";

    private final InviteRepository inviteRepository;
    private final UserAccountRepository userAccountRepository;
    private final CompanyRepository companyRepository;
    private final SharedProjectRepository sharedProjectRepository;
    private final ProjectMemberService projectMemberService;
    private final PermissionService permissionService;
    private final RoleService roleService;
    private final KeyedHasher keyedHasher;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final AuthRateLimiter authRateLimiter;
    private final EmailSender emailSender;
    private final AuthProperties authProperties;
    private final AuditService auditService;
    private final CompanyContext companyContext;
    private final Clock clock;

    public InviteServiceImpl(InviteRepository inviteRepository, UserAccountRepository userAccountRepository,
                             CompanyRepository companyRepository, SharedProjectRepository sharedProjectRepository,
                             ProjectMemberService projectMemberService, PermissionService permissionService,
                             RoleService roleService, KeyedHasher keyedHasher, PasswordEncoder passwordEncoder,
                             PasswordPolicy passwordPolicy, AuthRateLimiter authRateLimiter, EmailSender emailSender,
                             AuthProperties authProperties, AuditService auditService, CompanyContext companyContext) {
        this.inviteRepository = inviteRepository;
        this.userAccountRepository = userAccountRepository;
        this.companyRepository = companyRepository;
        this.sharedProjectRepository = sharedProjectRepository;
        this.projectMemberService = projectMemberService;
        this.permissionService = permissionService;
        this.roleService = roleService;
        this.keyedHasher = keyedHasher;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.authRateLimiter = authRateLimiter;
        this.emailSender = emailSender;
        this.authProperties = authProperties;
        this.auditService = auditService;
        this.companyContext = companyContext;
        this.clock = Clock.systemUTC();
    }

    @Override
    @Transactional
    public InviteResponse createInvite(CreateInviteRequest request, HttpServletRequest httpRequest) {
        UserAccount inviter = permissionService.requirePermission(Permission.MEMBERS_INVITE);
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        authRateLimiter.acquire("invite-company:" + inviter.getCompanyId(), INVITES_PER_MINUTE_PER_COMPANY);
        Long companyId = inviter.getCompanyId();
        String email = requireEmail(request.email());
        RoleAssignment role = roleService.resolve(request.role(), request.customRoleId());
        roleService.requireMayGrant(inviter, role);
        List<InviteProjectAccess> projectAccess = requireProjectAccess(inviter, request.projects());

        Optional<UserAccount> sameEmail = userAccountRepository.findByCompanyIdAndEmailIgnoreCase(companyId, email);
        UserAccount existing = request.userAccountId() == null ? sameEmail.orElse(null)
                : userAccountRepository.findByCompanyIdAndUserAccountId(companyId, request.userAccountId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Member not found"));
        if (existing != null && existing.isActive()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This person is already a member of your company");
        }
        if (existing != null && sameEmail.isPresent() && !sameEmail.get().getUserAccountId().equals(existing.getUserAccountId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Another account of your company uses this email");
        }
        if (inviteRepository.findAllByCompanyIdAndEmailIgnoreCaseAndInviteStatus(companyId, email, InviteStatus.PENDING)
                .stream().anyMatch(invite -> invite.isUsableAt(clock.instant()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This email already has a pending invite; resend it");
        }

        String token = keyedHasher.newToken(32);
        Instant now = clock.instant();
        Invite invite = inviteRepository.save(new Invite(companyId, email, role.companyRole(), role.customRoleId(),
                existing == null ? null : existing.getUserAccountId(), projectAccess, inviter.getUserAccountId(),
                keyedHasher.hash(TOKEN_PURPOSE, token), now, now.plus(TIME_TO_LIVE)));
        sendInviteEmail(invite, token, inviter);
        auditService.recordAuditEvent(AuditEventType.INVITE_CREATED, inviter.getUserAccountId(), null,
                "invite #" + invite.getInviteId() + ": " + role.companyRole() + ", " + projectAccess.size()
                        + " project(s)");
        return toResponse(invite);
    }

    @Override
    @Transactional(readOnly = true)
    public List<InviteResponse> listInvites() {
        UserAccount caller = requireInviteManager();
        return inviteRepository.findAllByCompanyIdOrderByCreatedAtDesc(caller.getCompanyId()).stream()
                .map(this::toResponse).toList();
    }

    @Override
    @Transactional
    public InviteResponse resendInvite(Long inviteId) {
        UserAccount caller = permissionService.requirePermission(Permission.MEMBERS_INVITE);
        Invite invite = requirePendingInviteOf(caller, inviteId);
        Instant now = clock.instant();
        if (now.isBefore(invite.getLastSentAt().plus(RESEND_COOLDOWN))) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Wait a minute before sending it again");
        }
        String token = keyedHasher.newToken(32);
        invite.resend(keyedHasher.hash(TOKEN_PURPOSE, token), now, now.plus(TIME_TO_LIVE));
        inviteRepository.saveAndFlush(invite);
        sendInviteEmail(invite, token, caller);
        auditService.recordAuditEvent(AuditEventType.INVITE_RESENT, caller.getUserAccountId(), null,
                "invite #" + invite.getInviteId());
        return toResponse(invite);
    }

    @Override
    @Transactional
    public void revokeInvite(Long inviteId) {
        UserAccount caller = permissionService.requirePermission(Permission.MEMBERS_INVITE);
        Invite invite = requirePendingInviteOf(caller, inviteId);
        invite.revoke(clock.instant());
        auditService.recordAuditEvent(AuditEventType.INVITE_REVOKED, caller.getUserAccountId(), null,
                "invite #" + invite.getInviteId());
    }

    @Override
    @Transactional(readOnly = true)
    public InviteLookupResponse lookup(String token, HttpServletRequest httpRequest) {
        authRateLimiter.acquire("invite-ip:" + httpRequest.getRemoteAddr(), LOOKUPS_PER_MINUTE_PER_IP);
        Invite invite = requireUsableInvite(token);
        return companyContext.callAs(invite.getCompanyId(), () -> {
            Company company = requireActiveCompany(invite.getCompanyId());
            return new InviteLookupResponse(company.getName(), company.getSlug(), nameOf(invite.getInvitedByUserAccountId()),
                    roleService.nameOf(new RoleAssignment(invite.getCompanyRole(), invite.getCustomRoleId())),
                    invite.getEmail(), invite.getExistingUserAccountId() != null);
        });
    }

    @Override
    @Transactional
    public AcceptInviteResponse accept(AcceptInviteRequest request, HttpServletRequest httpRequest) {
        authRateLimiter.acquire("invite-ip:" + httpRequest.getRemoteAddr(), LOOKUPS_PER_MINUTE_PER_IP);
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        Invite invite = requireUsableInvite(request.token());
        String name = request.name() == null ? "" : request.name().strip();
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH || name.chars().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter your name (up to 100 characters)");
        }
        passwordPolicy.requireAcceptable(request.password());
        String passwordHash = passwordEncoder.encode(request.password());
        return companyContext.callAs(invite.getCompanyId(), () -> {
            Company company = requireActiveCompany(invite.getCompanyId());
            UserAccount member = joinCompany(invite, name, passwordHash);
            for (InviteProjectAccess access : invite.getProjectAccess()) {
                projectMemberService.grantFromInvite(access.getSharedProjectId(), member, access.getSharedFolderPath(),
                        invite.getInvitedByUserAccountId());
            }
            invite.accept(member.getUserAccountId(), clock.instant());
            auditService.recordAuditEvent(AuditEventType.INVITE_ACCEPTED, member.getUserAccountId(), null,
                    "invite #" + invite.getInviteId() + ": user #" + member.getUserAccountId());
            startAuthenticatorEnrolment(httpRequest, company, member);
            return new AcceptInviteResponse(company.getName(), company.getSlug());
        });
    }

    /** A new account, or the INVITED/removed account the invite is for (keeps its project access). */
    private UserAccount joinCompany(Invite invite, String name, String passwordHash) {
        Long companyId = invite.getCompanyId();
        if (invite.getExistingUserAccountId() != null) {
            UserAccount existing = userAccountRepository.findByCompanyIdAndUserAccountId(companyId,
                            invite.getExistingUserAccountId())
                    .filter(account -> !account.isActive())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.GONE, USED_LINK));
            existing.clearAuthenticator();
            existing.acceptInvite(name, invite.getEmail(), passwordHash, invite.getCompanyRole(), invite.getCustomRoleId());
            return existing;
        }
        if (userAccountRepository.findByCompanyIdAndEmailIgnoreCase(companyId, invite.getEmail()).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This email already has an account here. Sign in instead.");
        }
        CompanyRole role = invite.getCompanyRole();
        Long customRoleId = invite.getCustomRoleId();
        if (role == CompanyRole.CUSTOM && customRoleId == null) {
            role = CompanyRole.VIEWER; // its custom role was deleted meanwhile: the safest built-in role
        }
        return userAccountRepository.save(UserAccount.fromInvite(companyId, name, invite.getEmail(), passwordHash,
                role, customRoleId));
    }

    /** Same as after sign-up: a fresh session that may only set up the authenticator (then the user is signed in). */
    private static void startAuthenticatorEnrolment(HttpServletRequest httpRequest, Company company, UserAccount member) {
        HttpSession oldSession = httpRequest.getSession(false);
        if (oldSession != null) {
            oldSession.invalidate();
        }
        httpRequest.getSession(true).setAttribute(UserSessionService.ENROLMENT_KEY,
                new AuthenticatorEnrolment(company.getCompanyId(), member.getUserAccountId()));
    }

    private Invite requireUsableInvite(String token) {
        if (token == null || token.isBlank() || token.length() > 200) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, UNKNOWN_LINK);
        }
        Invite invite = inviteRepository.findByTokenHash(keyedHasher.hash(TOKEN_PURPOSE, token.strip()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, UNKNOWN_LINK));
        Instant now = clock.instant();
        return switch (invite.getInviteStatus()) {
            case ACCEPTED -> throw new ResponseStatusException(HttpStatus.GONE, USED_LINK);
            case REVOKED -> throw new ResponseStatusException(HttpStatus.GONE, REVOKED_LINK);
            case PENDING -> {
                if (invite.isExpiredAt(now)) {
                    throw new ResponseStatusException(HttpStatus.GONE, EXPIRED_LINK);
                }
                yield invite;
            }
        };
    }

    private Invite requirePendingInviteOf(UserAccount caller, Long inviteId) {
        Invite invite = inviteRepository.findByCompanyIdAndInviteId(caller.getCompanyId(), inviteId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invite not found"));
        if (invite.getInviteStatus() != InviteStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This invite was already accepted or withdrawn");
        }
        // Nobody manages an invite for a role they could not give themselves.
        roleService.requireMayGrant(caller, new RoleAssignment(invite.getCompanyRole(), invite.getCustomRoleId()));
        return invite;
    }

    private List<InviteProjectAccess> requireProjectAccess(UserAccount inviter, List<ProjectAccessRequest> projects) {
        List<ProjectAccessRequest> requested = projects == null ? List.of() : projects;
        if (requested.size() > MAX_PROJECTS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Up to 50 projects per invite");
        }
        List<InviteProjectAccess> access = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (ProjectAccessRequest project : requested) {
            if (project == null || project.projectId() == null || !seen.add(project.projectId())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose each project once");
            }
            permissionService.requireProjectPermission(inviter.getUserAccountId(), project.projectId(),
                    Permission.PROJECT_MEMBERS_MANAGE);
            String folder = switch (project.access() == null ? "" : project.access()) {
                case "WHOLE" -> null;
                case "FOLDER" -> {
                    String normalized = projectMemberService.normalizeFolder(project.folder());
                    if (normalized == null) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter the folder to share");
                    }
                    yield normalized;
                }
                default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose whole project or a folder");
            };
            access.add(new InviteProjectAccess(project.projectId(), folder));
        }
        return access;
    }

    private void sendInviteEmail(Invite invite, String token, UserAccount inviter) {
        Company company = requireActiveCompany(invite.getCompanyId());
        String link = authProperties.frontendBaseUrl() + "/invite/accept?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8);
        String inviterName = displayNameOf(inviter);
        String roleName = roleService.nameOf(new RoleAssignment(invite.getCompanyRole(), invite.getCustomRoleId()));
        emailSender.send(invite.getEmail(), inviterName + " invited you to " + company.getName() + " on SecureDev",
                inviterName + " invited you to join " + company.getName() + " on SecureDev as " + roleName + ".\n\n"
                        + "Accept the invite (the link works once, until "
                        + DateTimeFormatter.ofPattern("d MMM yyyy HH:mm 'UTC'", Locale.ENGLISH)
                        .format(invite.getExpiresAt().atOffset(ZoneOffset.UTC)) + "):\n" + link + "\n\n"
                        + "You'll choose a password and set up an authenticator app. If you didn't expect this, "
                        + "ignore this email.\n");
    }

    private InviteResponse toResponse(Invite invite) {
        Instant now = clock.instant();
        String status = invite.isExpiredAt(now) ? "EXPIRED" : invite.getInviteStatus().name();
        List<ProjectAccessResponse> projects = invite.getProjectAccess().stream()
                .map(access -> new ProjectAccessResponse(access.getSharedProjectId(),
                        sharedProjectRepository.findByCompanyIdAndSharedProjectId(invite.getCompanyId(),
                                access.getSharedProjectId()).map(SharedProject::getGithubRepoFullName).orElse(null),
                        access.getSharedFolderPath()))
                .toList();
        RoleAssignment role = new RoleAssignment(invite.getCompanyRole(), invite.getCustomRoleId());
        return new InviteResponse(invite.getInviteId(), invite.getEmail(), invite.getCompanyRole().name(),
                invite.getCustomRoleId(), roleService.nameOf(role), status, invite.getExistingUserAccountId() != null,
                projects, nameOf(invite.getInvitedByUserAccountId()), invite.getCreatedAt(), invite.getExpiresAt(),
                invite.getLastSentAt(), invite.getAcceptedAt());
    }

    private UserAccount requireInviteManager() {
        UserAccount caller = permissionService.requirePermission(Permission.MEMBERS_INVITE);
        return caller;
    }

    private String nameOf(Long userAccountId) {
        return userAccountRepository.findByCompanyIdAndUserAccountId(companyContext.requireCompanyId(), userAccountId)
                .map(InviteServiceImpl::displayNameOf).orElse("A teammate");
    }

    private static String displayNameOf(UserAccount userAccount) {
        return userAccount.getDisplayName() != null ? userAccount.getDisplayName()
                : userAccount.getGithubLogin() != null ? userAccount.getGithubLogin() : "A teammate";
    }

    private Company requireActiveCompany(Long companyId) {
        return companyRepository.findById(companyId).filter(Company::isActive)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.GONE, REVOKED_LINK));
    }

    private static String requireEmail(String rawEmail) {
        String email = rawEmail == null ? "" : rawEmail.strip().toLowerCase(Locale.ROOT);
        if (email.length() > 254 || !EMAIL.matcher(email).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid email address");
        }
        return email;
    }
}
