package com.securedev.backend.githubsettings;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.githubapp.GithubAppClient;
import com.securedev.backend.githubapp.GithubInstallation;
import com.securedev.backend.githubapp.GithubInstallationRepository;
import com.securedev.backend.githubapp.GithubInstallationStatus;
import com.securedev.backend.githubapp.dto.GithubAccessibleRepository;
import com.securedev.backend.githubsettings.GithubSettingsResponses.GithubAccessCheckResponse;
import com.securedev.backend.githubsettings.GithubSettingsResponses.GithubSettingsResponse;
import com.securedev.backend.githubsettings.GithubSettingsResponses.InstallationResponse;
import com.securedev.backend.githubsettings.GithubSettingsResponses.SettingsRepositoryResponse;
import com.securedev.backend.onboarding.GithubConnectService;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.project.SharedProjectAppAccessService;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.project.SharedProjectStatus;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class GithubSettingsServiceImpl implements GithubSettingsService {

    private static final Logger LOGGER = LoggerFactory.getLogger(GithubSettingsServiceImpl.class);

    private final PermissionService permissionService;
    private final GithubInstallationRepository githubInstallationRepository;
    private final GithubAppClient githubAppClient;
    private final GithubConnectService githubConnectService;
    private final SharedProjectRepository sharedProjectRepository;
    private final SharedProjectAppAccessService sharedProjectAppAccessService;
    private final UserAccountRepository userAccountRepository;
    private final AuditService auditService;

    public GithubSettingsServiceImpl(PermissionService permissionService,
                                     GithubInstallationRepository githubInstallationRepository,
                                     GithubAppClient githubAppClient, GithubConnectService githubConnectService,
                                     SharedProjectRepository sharedProjectRepository,
                                     SharedProjectAppAccessService sharedProjectAppAccessService,
                                     UserAccountRepository userAccountRepository, AuditService auditService) {
        this.permissionService = permissionService;
        this.githubInstallationRepository = githubInstallationRepository;
        this.githubAppClient = githubAppClient;
        this.githubConnectService = githubConnectService;
        this.sharedProjectRepository = sharedProjectRepository;
        this.sharedProjectAppAccessService = sharedProjectAppAccessService;
        this.userAccountRepository = userAccountRepository;
        this.auditService = auditService;
    }

    @Override
    @Transactional(readOnly = true)
    public GithubSettingsResponse getGithubSettings() {
        Long companyId = permissionService.requirePermission(Permission.GITHUB_MANAGE).getCompanyId();
        List<GithubInstallation> installations = githubInstallationRepository.findAllByCompanyIdOrderByLinkedAtAsc(companyId);
        List<SharedProject> projects = sharedProjectRepository.findAllByCompanyIdOrderByGithubRepoOwnerAscGithubRepoNameAsc(companyId);
        return new GithubSettingsResponse(
                installations.stream().anyMatch(installation -> installation.getInstallationStatus() == GithubInstallationStatus.ACTIVE),
                installations.stream().map(installation -> new InstallationResponse(installation.getGithubInstallationId(),
                        installation.getAccountLogin(), installation.getInstallationStatus().name(), installation.getLinkedAt(),
                        nameOf(companyId, installation.getLinkedByUserAccountId()))).toList(),
                manageOnGithubUrl(), projects.size(), projects.stream().filter(project -> !project.isActive()).count());
    }

    @Override
    @Transactional(readOnly = true)
    public List<SettingsRepositoryResponse> listRepositories() {
        Long companyId = permissionService.requirePermission(Permission.GITHUB_MANAGE).getCompanyId();
        List<SharedProject> projects = sharedProjectRepository.findAllByCompanyIdOrderByGithubRepoOwnerAscGithubRepoNameAsc(companyId);
        List<SettingsRepositoryResponse> repositories = new ArrayList<>();
        for (GithubInstallation installation : activeInstallations(companyId)) {
            for (GithubAccessibleRepository repository : repositoriesOf(installation)) {
                String fullName = repository.owner() + "/" + repository.name();
                SharedProject project = projects.stream()
                        .filter(candidate -> candidate.getGithubRepoFullName().equalsIgnoreCase(fullName))
                        .findFirst().orElse(null);
                repositories.add(new SettingsRepositoryResponse(installation.getGithubInstallationId(), repository.owner(),
                        repository.name(), repository.privateRepository(),
                        project == null ? null : project.getSharedProjectId(),
                        project == null ? null : project.getSharedProjectStatus().name()));
            }
        }
        return repositories;
    }

    /** Not one transaction: GitHub is asked first; each project change commits (and alerts) on its own. */
    @Override
    public GithubAccessCheckResponse checkAgain() {
        UserAccount checker = permissionService.requirePermission(Permission.GITHUB_MANAGE);
        Long companyId = checker.getCompanyId();
        int repositoryCount = 0;
        int disabled = 0;
        int enabled = 0;
        for (GithubInstallation installation : activeInstallations(companyId)) {
            List<GithubAccessibleRepository> repositories = repositoriesOf(installation);
            repositoryCount += repositories.size();
            Set<String> accessible = repositories.stream()
                    .map(repository -> (repository.owner() + "/" + repository.name()).toLowerCase(Locale.ROOT))
                    .collect(Collectors.toSet());
            for (SharedProject project : sharedProjectRepository.findAllByCompanyIdOrderByGithubRepoOwnerAscGithubRepoNameAsc(companyId)) {
                if (!installation.getGithubInstallationId().equals(project.getGithubAppInstallationId())) {
                    continue;
                }
                boolean stillAccessible = accessible.contains(project.getGithubRepoFullName().toLowerCase(Locale.ROOT));
                if (!stillAccessible && sharedProjectAppAccessService.disableProjectForRepository(
                        installation.getGithubInstallationId(), project.getGithubRepoFullName())) {
                    disabled++;
                } else if (stillAccessible && project.getSharedProjectStatus() == SharedProjectStatus.APP_ACCESS_REMOVED
                        && sharedProjectAppAccessService.enableProjectForRepository(
                        installation.getGithubInstallationId(), project.getGithubRepoFullName())) {
                    enabled++;
                }
            }
        }
        auditService.recordAuditEvent(AuditEventType.GITHUB_ACCESS_CHECKED, checker.getUserAccountId(), null,
                repositoryCount + " repositories, " + disabled + " disabled, " + enabled + " enabled");
        return new GithubAccessCheckResponse(repositoryCount, disabled, enabled);
    }

    private List<GithubInstallation> activeInstallations(Long companyId) {
        return githubInstallationRepository.findAllByCompanyIdAndInstallationStatus(companyId, GithubInstallationStatus.ACTIVE);
    }

    private List<GithubAccessibleRepository> repositoriesOf(GithubInstallation installation) {
        try {
            return githubAppClient.listInstallationRepositories(installation.getGithubInstallationId());
        } catch (RestClientException githubFailure) {
            LOGGER.warn("Repositories of installation {} not listed ({})", installation.getGithubInstallationId(),
                    githubFailure.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub did not answer. Please try again in a moment.");
        }
    }

    private String manageOnGithubUrl() {
        try {
            return githubConnectService.installUrl();
        } catch (ResponseStatusException notConfigured) {
            return null;
        }
    }

    private String nameOf(Long companyId, Long userAccountId) {
        return userAccountId == null ? null : userAccountRepository.findByCompanyIdAndUserAccountId(companyId, userAccountId)
                .map(user -> user.getDisplayName() != null ? user.getDisplayName() : user.getEmail())
                .orElse(null);
    }
}
