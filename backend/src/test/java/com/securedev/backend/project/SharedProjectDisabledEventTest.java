package com.securedev.backend.project;

import com.securedev.backend.githubapp.GithubInstallation;
import com.securedev.backend.githubapp.GithubInstallationRepository;
import java.time.Instant;
import java.util.Optional;

import com.securedev.backend.audit.AuditService;
import com.securedev.backend.company.TestCompanies;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Feature I (I.8): losing GitHub App access tells other modules (terminals, containers); re-enabling does not. */
class SharedProjectDisabledEventTest {

    private final SharedProjectRepository sharedProjectRepository = mock(SharedProjectRepository.class);
    private final ApplicationEventPublisher applicationEventPublisher = mock(ApplicationEventPublisher.class);
    private final GithubInstallationRepository githubInstallationRepository = mock(GithubInstallationRepository.class);
    private final SharedProjectAppAccessService sharedProjectAppAccessService = new SharedProjectAppAccessServiceImpl(
            sharedProjectRepository, mock(AuditService.class), applicationEventPublisher, TestCompanies.fixedContext(1L),
            githubInstallationRepository);

    private SharedProject projectWithStatus(SharedProjectStatus sharedProjectStatus) {
        SharedProject sharedProject = mock(SharedProject.class);
        when(sharedProject.getSharedProjectId()).thenReturn(2L);
        when(sharedProject.getCompanyId()).thenReturn(1L);
        when(sharedProject.getGithubRepoOwner()).thenReturn("acme");
        when(sharedProject.getGithubRepoName()).thenReturn("app");
        when(sharedProject.getSharedProjectStatus()).thenReturn(sharedProjectStatus);
        when(sharedProject.isActive()).thenReturn(sharedProjectStatus == SharedProjectStatus.ACTIVE);
        when(sharedProject.getGithubAppInstallationId()).thenReturn(1L);
        when(sharedProject.getGithubRepoFullName()).thenReturn("acme/app");
        when(githubInstallationRepository.findByGithubInstallationId(1L))
                .thenReturn(Optional.of(new GithubInstallation(1L, 1L, "acme", null, Instant.EPOCH)));
        return sharedProject;
    }

    @Test
    void repositoryRemovedFromTheAppPublishesDisabled() {
        SharedProject activeProject = projectWithStatus(SharedProjectStatus.ACTIVE);
        when(sharedProjectRepository.findAllByCompanyIdAndGithubAppInstallationId(1L, 1L)).thenReturn(List.of(activeProject));

        sharedProjectAppAccessService.disableProjectForRepository(1L, "acme/app");

        verify(applicationEventPublisher).publishEvent(new SharedProjectDisabledEvent(1L, 2L));
    }

    @Test
    void unsuspendingDoesNotPublishDisabled() {
        SharedProject suspendedProject = projectWithStatus(SharedProjectStatus.APP_SUSPENDED);
        when(sharedProjectRepository.findAllByCompanyIdAndGithubAppInstallationId(1L, 1L)).thenReturn(List.of(suspendedProject));

        sharedProjectAppAccessService.enableProjectsForInstallation(1L);

        verify(applicationEventPublisher, never()).publishEvent(any(SharedProjectDisabledEvent.class));
    }
}
