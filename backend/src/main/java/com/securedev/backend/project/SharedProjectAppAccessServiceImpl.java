package com.securedev.backend.project;

import java.util.List;
import com.securedev.backend.githubapp.GithubInstallationStatus;
import com.securedev.backend.githubapp.GithubInstallationRepository;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
public class SharedProjectAppAccessServiceImpl implements SharedProjectAppAccessService {

    private final SharedProjectRepository sharedProjectRepository;
    private final AuditService auditService;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final CompanyContext companyContext;
    private final GithubInstallationRepository githubInstallationRepository;

    public SharedProjectAppAccessServiceImpl(SharedProjectRepository sharedProjectRepository,
                                             AuditService auditService,
                                             ApplicationEventPublisher applicationEventPublisher,
                                             CompanyContext companyContext,
                                             GithubInstallationRepository githubInstallationRepository) {
        this.githubInstallationRepository = githubInstallationRepository;
        this.companyContext = companyContext;
        this.sharedProjectRepository = sharedProjectRepository;
        this.auditService = auditService;
        this.applicationEventPublisher = applicationEventPublisher;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<GithubLinkedProject> findActiveProjectForRepository(Long githubAppInstallationId,
                                                                         String githubRepoFullName) {
        return findProjectOfInstallation(githubAppInstallationId, githubRepoFullName)
                .filter(SharedProject::isActive)
                .map(sharedProject -> new GithubLinkedProject(
                        sharedProject.getCompanyId(),
                        sharedProject.getSharedProjectId(),
                        sharedProject.getGithubRepoFullName(),
                        sharedProject.getGithubRepoName(),
                        sharedProject.getGithubAppInstallationId(),
                        sharedProject.getDefaultBranchName()));
    }

    @Override
    @Transactional
    public int disableProjectsForInstallation(Long githubAppInstallationId, SharedProjectStatus disabledStatus) {
        if (githubAppInstallationId == null || disabledStatus == SharedProjectStatus.ACTIVE) {
            throw new IllegalArgumentException("A disabled status and an installation id are required");
        }
        changeInstallationStatus(githubAppInstallationId, disabledStatus == SharedProjectStatus.APP_ACCESS_REMOVED
                ? GithubInstallationStatus.REMOVED : GithubInstallationStatus.SUSPENDED);
        int changedProjectCount = 0;
        for (SharedProject sharedProject : projectsOfInstallation(githubAppInstallationId)) {
            // Suspension never hides a removal: only ACTIVE projects become APP_SUSPENDED.
            boolean canChange = disabledStatus == SharedProjectStatus.APP_ACCESS_REMOVED
                    ? sharedProject.getSharedProjectStatus() != SharedProjectStatus.APP_ACCESS_REMOVED
                    : sharedProject.isActive();
            if (canChange) {
                changeProjectStatus(sharedProject, disabledStatus, AuditEventType.PROJECT_DISABLED, "installation");
                changedProjectCount++;
            }
        }
        return changedProjectCount;
    }

    @Override
    @Transactional
    public int enableProjectsForInstallation(Long githubAppInstallationId) {
        if (githubAppInstallationId == null) {
            return 0;
        }
        changeInstallationStatus(githubAppInstallationId, GithubInstallationStatus.ACTIVE);
        int changedProjectCount = 0;
        for (SharedProject sharedProject : projectsOfInstallation(githubAppInstallationId)) {
            if (sharedProject.getSharedProjectStatus() == SharedProjectStatus.APP_SUSPENDED) {
                changeProjectStatus(sharedProject, SharedProjectStatus.ACTIVE, AuditEventType.PROJECT_ENABLED,
                        "installation unsuspended");
                changedProjectCount++;
            }
        }
        return changedProjectCount;
    }

    @Override
    @Transactional
    public boolean disableProjectForRepository(Long githubAppInstallationId, String githubRepoFullName) {
        Optional<SharedProject> removedProject = findProjectOfInstallation(githubAppInstallationId, githubRepoFullName)
                .filter(sharedProject -> sharedProject.getSharedProjectStatus() != SharedProjectStatus.APP_ACCESS_REMOVED);
        removedProject.ifPresent(sharedProject -> changeProjectStatus(sharedProject,
                SharedProjectStatus.APP_ACCESS_REMOVED, AuditEventType.PROJECT_DISABLED, "repository removed from App"));
        return removedProject.isPresent();
    }

    @Override
    @Transactional
    public boolean enableProjectForRepository(Long githubAppInstallationId, String githubRepoFullName) {
        Optional<SharedProject> returnedProject = findProjectOfInstallation(githubAppInstallationId, githubRepoFullName)
                .filter(sharedProject -> sharedProject.getSharedProjectStatus() == SharedProjectStatus.APP_ACCESS_REMOVED);
        returnedProject.ifPresent(sharedProject -> changeProjectStatus(sharedProject, SharedProjectStatus.ACTIVE,
                AuditEventType.PROJECT_ENABLED, "repository added to App"));
        return returnedProject.isPresent();
    }

    @Override
    @Transactional
    public boolean changeDefaultBranch(Long sharedProjectId, String githubDefaultBranchName) {
        if (!DefaultBranchNames.isValid(githubDefaultBranchName)) {
            return false;
        }
        return sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId)
                .filter(sharedProject -> !githubDefaultBranchName.equals(sharedProject.getDefaultBranchName()))
                .map(sharedProject -> {
                    String previousDefaultBranchName = sharedProject.getDefaultBranchName();
                    sharedProject.setDefaultBranchName(githubDefaultBranchName);
                    auditService.recordAuditEvent(AuditEventType.PROJECT_DEFAULT_BRANCH_CHANGED, null, sharedProjectId,
                            sharedProject.getGithubRepoFullName() + ": " + previousDefaultBranchName
                                    + " -> " + githubDefaultBranchName);
                    return true;
                })
                .orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isKnownInstallation(Long githubAppInstallationId) {
        return githubAppInstallationId != null
                && githubInstallationRepository.findByGithubInstallationId(githubAppInstallationId).isPresent();
    }

    /** Feature O4: the installation names its one company; only that company's projects are looked at. */
    private List<SharedProject> projectsOfInstallation(Long githubAppInstallationId) {
        return githubInstallationRepository.findByGithubInstallationId(githubAppInstallationId)
                .map(installation -> sharedProjectRepository.findAllByCompanyIdAndGithubAppInstallationId(
                        installation.getCompanyId(), githubAppInstallationId))
                .orElse(List.of());
    }

    private void changeInstallationStatus(Long githubAppInstallationId, GithubInstallationStatus installationStatus) {
        githubInstallationRepository.findByGithubInstallationId(githubAppInstallationId)
                .ifPresent(installation -> installation.changeStatus(installationStatus));
    }

    /** Repo name AND installation id must both match: a payload for another installation never touches it. */
    private Optional<SharedProject> findProjectOfInstallation(Long githubAppInstallationId, String githubRepoFullName) {
        if (githubAppInstallationId == null || githubRepoFullName == null) {
            return Optional.empty();
        }
        String[] ownerAndName = githubRepoFullName.split("/", -1);
        if (ownerAndName.length != 2 || ownerAndName[0].isBlank() || ownerAndName[1].isBlank()) {
            return Optional.empty();
        }
        return projectsOfInstallation(githubAppInstallationId).stream()
                .filter(sharedProject -> sharedProject.getGithubRepoOwner().equalsIgnoreCase(ownerAndName[0])
                        && sharedProject.getGithubRepoName().equalsIgnoreCase(ownerAndName[1]))
                .findFirst();
    }

    /** Webhooks carry no session: the change, its event and its audit run in the project's company. */
    private void changeProjectStatus(SharedProject sharedProject, SharedProjectStatus newStatus,
                                     AuditEventType auditEventType, String safeReason) {
        companyContext.runAs(sharedProject.getCompanyId(),
                () -> changeProjectStatusInItsCompany(sharedProject, newStatus, auditEventType, safeReason));
    }

    private void changeProjectStatusInItsCompany(SharedProject sharedProject, SharedProjectStatus newStatus,
                                                 AuditEventType auditEventType, String safeReason) {
        sharedProject.setSharedProjectStatus(newStatus);
        if (newStatus != SharedProjectStatus.ACTIVE) {
            // E.g. the terminal module closes terminals and removes containers (after the commit).
            applicationEventPublisher.publishEvent(new SharedProjectDisabledEvent(sharedProject.getCompanyId(),
                    sharedProject.getSharedProjectId()));
        }
        // Repo + status + fixed reason only: never payload values beyond the repo name we already store.
        auditService.recordAuditEvent(auditEventType, null, sharedProject.getSharedProjectId(),
                sharedProject.getGithubRepoFullName() + ": " + newStatus + " (" + safeReason + ")");
    }
}
