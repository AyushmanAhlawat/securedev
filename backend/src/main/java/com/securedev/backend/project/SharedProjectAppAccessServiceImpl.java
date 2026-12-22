package com.securedev.backend.project;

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

    public SharedProjectAppAccessServiceImpl(SharedProjectRepository sharedProjectRepository,
                                             AuditService auditService,
                                             ApplicationEventPublisher applicationEventPublisher,
                                             CompanyContext companyContext) {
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
        int changedProjectCount = 0;
        for (SharedProject sharedProject : sharedProjectRepository.findAllByGithubAppInstallationId(githubAppInstallationId)) {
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
        int changedProjectCount = 0;
        for (SharedProject sharedProject : sharedProjectRepository.findAllByGithubAppInstallationId(githubAppInstallationId)) {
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

    /** Repo name AND installation id must both match: a payload for another installation never touches it. */
    private Optional<SharedProject> findProjectOfInstallation(Long githubAppInstallationId, String githubRepoFullName) {
        if (githubAppInstallationId == null || githubRepoFullName == null) {
            return Optional.empty();
        }
        String[] ownerAndName = githubRepoFullName.split("/", -1);
        if (ownerAndName.length != 2 || ownerAndName[0].isBlank() || ownerAndName[1].isBlank()) {
            return Optional.empty();
        }
        return sharedProjectRepository.findAllByGithubAppInstallationId(githubAppInstallationId).stream()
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
