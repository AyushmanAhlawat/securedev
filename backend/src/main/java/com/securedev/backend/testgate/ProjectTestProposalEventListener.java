package com.securedev.backend.testgate;

import com.securedev.backend.config.ToolchainAsyncConfig;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.SharedProjectConnectedEvent;
import com.securedev.backend.projectservices.ProjectServicesProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** After a project is connected (and committed): proposes its tests in the background (like services, I3). */
@Component
public class ProjectTestProposalEventListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProjectTestProposalEventListener.class);

    private final ProjectTestProposalService projectTestProposalService;
    private final RepositoryMirrorService repositoryMirrorService;
    private final GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;
    private final TaskExecutor mirrorProposalExecutor;
    private final ProjectServicesProperties projectServicesProperties;

    public ProjectTestProposalEventListener(ProjectTestProposalService projectTestProposalService,
                                            RepositoryMirrorService repositoryMirrorService,
                                            GithubAppInstallationTokenProvider githubAppInstallationTokenProvider,
                                            @Qualifier(ToolchainAsyncConfig.TOOLCHAIN_INSTALL_EXECUTOR)
                                            TaskExecutor mirrorProposalExecutor,
                                            ProjectServicesProperties projectServicesProperties) {
        this.projectTestProposalService = projectTestProposalService;
        this.repositoryMirrorService = repositoryMirrorService;
        this.githubAppInstallationTokenProvider = githubAppInstallationTokenProvider;
        this.mirrorProposalExecutor = mirrorProposalExecutor;
        this.projectServicesProperties = projectServicesProperties;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSharedProjectConnected(SharedProjectConnectedEvent event) {
        if (!projectServicesProperties.proposeOnConnect()) {
            return;
        }
        try {
            mirrorProposalExecutor.execute(() -> {
                try {
                    repositoryMirrorService.ensureFreshRepositoryMirror(event.sharedProjectId(), event.githubRepoFullName(),
                            githubAppInstallationTokenProvider.getRepositoryAccessToken(event.githubAppInstallationId(),
                                    event.githubRepoName()));
                } catch (RuntimeException mirrorFailure) {
                    LOGGER.warn("Project {}: mirror not ready for a test proposal ({})", event.sharedProjectId(),
                            mirrorFailure.getClass().getSimpleName());
                    return;
                }
                projectTestProposalService.proposeTestsFromMirror(event.sharedProjectId(), event.defaultBranchName());
            });
        } catch (TaskRejectedException queueFull) {
            LOGGER.warn("Project {}: test proposal skipped (queue full)", event.sharedProjectId());
        }
    }
}
