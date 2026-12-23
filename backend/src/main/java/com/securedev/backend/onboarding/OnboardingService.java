package com.securedev.backend.onboarding;

import com.securedev.backend.access.RoleAssignment;
import com.securedev.backend.access.RoleService;
import com.securedev.backend.invite.InviteRepository;
import com.securedev.backend.user.UserAccountStatus;
import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.company.Company;
import com.securedev.backend.company.CompanyRepository;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubInstallation;
import com.securedev.backend.githubapp.GithubInstallationRepository;
import com.securedev.backend.githubapp.GithubInstallationStatus;
import com.securedev.backend.githubapp.dto.GithubAccessibleRepository;
import com.securedev.backend.onboarding.OnboardingResponses.CreatedProjectResponse;
import com.securedev.backend.onboarding.OnboardingResponses.InstallationRepositoryResponse;
import com.securedev.backend.onboarding.OnboardingResponses.MeCompany;
import com.securedev.backend.onboarding.OnboardingResponses.MeResponse;
import com.securedev.backend.onboarding.OnboardingResponses.MeUser;
import com.securedev.backend.onboarding.OnboardingResponses.Onboarding;
import com.securedev.backend.onboarding.OnboardingResponses.RepositoryChoice;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.project.SharedProjectService;
import com.securedev.backend.project.dto.SharedProjectResponse;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

/**
 * Feature O4 onboarding: a company works with project data only after it connected GitHub (an installation linked
 * to it) and chose at least one repository. Until O3, the company OWNER holds the onboarding permissions.
 */
@Service
public class OnboardingService {

    private static final Logger LOGGER = LoggerFactory.getLogger(OnboardingService.class);
    static final int MAX_REPOSITORIES_PER_REQUEST = 50;

    private final CompanyRepository companyRepository;
    private final UserAccountRepository userAccountRepository;
    private final GithubInstallationRepository githubInstallationRepository;
    private final SharedProjectRepository sharedProjectRepository;
    private final SharedProjectService sharedProjectService;
    private final GithubAppClient githubAppClient;
    private final CurrentUserProvider currentUserProvider;
    private final AuditService auditService;
    private final Clock clock;
    private final PermissionService permissionService;
    private final InviteRepository inviteRepository;
    private final RoleService roleService;

    public OnboardingService(CompanyRepository companyRepository, UserAccountRepository userAccountRepository,
                             GithubInstallationRepository githubInstallationRepository,
                             SharedProjectRepository sharedProjectRepository, SharedProjectService sharedProjectService,
                             GithubAppClient githubAppClient, CurrentUserProvider currentUserProvider,
                             AuditService auditService,
                             PermissionService permissionService,
                             InviteRepository inviteRepository,
                             RoleService roleService) {
        this.roleService = roleService;
        this.inviteRepository = inviteRepository;
        this.permissionService = permissionService;
        this.companyRepository = companyRepository;
        this.userAccountRepository = userAccountRepository;
        this.githubInstallationRepository = githubInstallationRepository;
        this.sharedProjectRepository = sharedProjectRepository;
        this.sharedProjectService = sharedProjectService;
        this.githubAppClient = githubAppClient;
        this.currentUserProvider = currentUserProvider;
        this.auditService = auditService;
        this.clock = Clock.systemUTC();
    }

    @Transactional(readOnly = true)
    public MeResponse me() {
        UserAccount user = currentUserProvider.getCurrentUserAccount();
        Company company = companyRepository.findById(user.getCompanyId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in"));
        java.util.Set<Permission> permissions = permissionService.permissionsOf(user);
        boolean githubConnected = isGithubConnected(company.getCompanyId());
        long projectCount = sharedProjectRepository.countByCompanyId(company.getCompanyId());
        return new MeResponse(new MeUser(user.getUserAccountId(), user.getDisplayName(), user.getEmail(),
                user.getGithubLogin()), new MeCompany(company.getCompanyId(), company.getName(), company.getSlug()),
                user.getCompanyRole().name(),
                roleService.nameOf(new RoleAssignment(user.getCompanyRole(), user.getCustomRoleId())),
                permissions.stream().map(Permission::key).sorted().toList(),
                new Onboarding(githubConnected, projectCount, nextStep(company,
                        permissions.contains(Permission.MEMBERS_INVITE), githubConnected, projectCount).name()));
    }

    /** The gate: true while the signed-in company has not connected GitHub or chosen a repository. */
    @Transactional(readOnly = true)
    public boolean blocksProjectData(Long companyId) {
        return !isGithubConnected(companyId) || sharedProjectRepository.countByCompanyId(companyId) == 0;
    }

    @Transactional(readOnly = true)
    public boolean isGithubConnectedFor(Long companyId) {
        return isGithubConnected(companyId);
    }

    @Transactional(readOnly = true)
    public List<InstallationRepositoryResponse> listRepositories() {
        UserAccount user = permissionService.requirePermission(Permission.PROJECTS_CREATE);
        List<InstallationRepositoryResponse> repositories = new ArrayList<>();
        for (GithubInstallation installation : activeInstallations(user.getCompanyId())) {
            for (GithubAccessibleRepository repository : listOf(installation)) {
                repositories.add(new InstallationRepositoryResponse(installation.getGithubInstallationId(),
                        repository.owner(), repository.name(), repository.defaultBranch(),
                        repository.privateRepository(), sharedProjectRepository
                        .findByCompanyIdAndGithubRepoOwnerIgnoreCaseAndGithubRepoNameIgnoreCase(user.getCompanyId(),
                                repository.owner(), repository.name()).map(project -> project.isActive()).orElse(false)));
            }
        }
        return repositories;
    }

    /** Only repositories the company's own installations can access become projects. */
    @Transactional
    public List<CreatedProjectResponse> chooseRepositories(List<RepositoryChoice> choices) {
        UserAccount user = permissionService.requirePermission(Permission.PROJECTS_CREATE);
        if (choices == null || choices.isEmpty() || choices.size() > MAX_REPOSITORIES_PER_REQUEST) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose 1 to 50 repositories");
        }
        List<CreatedProjectResponse> created = new ArrayList<>();
        List<GithubInstallation> installations = activeInstallations(user.getCompanyId());
        for (RepositoryChoice choice : choices) {
            boolean found = false;
            for (GithubInstallation installation : installations) {
                for (GithubAccessibleRepository repository : listOf(installation)) {
                    if (repository.owner().equalsIgnoreCase(String.valueOf(choice.owner()))
                            && repository.name().equalsIgnoreCase(String.valueOf(choice.name()))) {
                        SharedProjectResponse project = sharedProjectService.connectFromCompanyInstallation(
                                user.getUserAccountId(), installation.getGithubInstallationId(), repository.owner(),
                                repository.name(), repository.defaultBranch());
                        created.add(new CreatedProjectResponse(project.sharedProjectId(),
                                repository.owner() + "/" + repository.name(), project.defaultBranchName()));
                        found = true;
                        break;
                    }
                }
                if (found) {
                    break;
                }
            }
            if (!found) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "A chosen repository is not part of your company's GitHub connection");
            }
        }
        return created;
    }

    @Transactional
    public void skipTeamInvite() {
        UserAccount user = permissionService.requirePermission(Permission.MEMBERS_INVITE);
        companyRepository.findById(user.getCompanyId()).ifPresent(company -> company.skipTeamInvite(clock.instant()));
        auditService.recordAuditEvent(AuditEventType.ONBOARDING_INVITE_SKIPPED, user.getUserAccountId(), null, null);
    }

    private OnboardingStep nextStep(Company company, boolean mayInvite, boolean githubConnected, long projectCount) {
        if (!githubConnected) {
            return OnboardingStep.CONNECT_GITHUB;
        }
        if (projectCount == 0) {
            return OnboardingStep.CHOOSE_REPOSITORIES;
        }
        if (mayInvite && company.getTeamInviteSkippedAt() == null
                && userAccountRepository.countByCompanyIdAndUserStatusNot(company.getCompanyId(),
                UserAccountStatus.REMOVED) <= 1
                && !inviteRepository.existsByCompanyId(company.getCompanyId())) {
            return OnboardingStep.INVITE_TEAM;
        }
        return OnboardingStep.DONE;
    }

    private boolean isGithubConnected(Long companyId) {
        return githubInstallationRepository.existsByCompanyIdAndInstallationStatus(companyId,
                GithubInstallationStatus.ACTIVE);
    }

    private List<GithubInstallation> activeInstallations(Long companyId) {
        return githubInstallationRepository.findAllByCompanyIdAndInstallationStatus(companyId,
                GithubInstallationStatus.ACTIVE);
    }

    private List<GithubAccessibleRepository> listOf(GithubInstallation installation) {
        try {
            return githubAppClient.listInstallationRepositories(installation.getGithubInstallationId());
        } catch (RestClientException githubFailure) {
            LOGGER.warn("Repositories of installation {} not listed ({})", installation.getGithubInstallationId(),
                    githubFailure.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "GitHub did not answer. Please try again in a moment.");
        }
    }


}
