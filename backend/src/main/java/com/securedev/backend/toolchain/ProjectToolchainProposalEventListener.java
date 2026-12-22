package com.securedev.backend.toolchain;

import com.securedev.backend.config.ToolchainAsyncConfig;
import com.securedev.backend.project.SharedProjectConnectedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** After a project is connected (and committed), reads its tool files in the background. */
@Component
public class ProjectToolchainProposalEventListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProjectToolchainProposalEventListener.class);

    private final ProjectToolchainProposalService projectToolchainProposalService;
    private final ToolchainProperties toolchainProperties;
    private final TaskExecutor toolchainInstallExecutor;

    public ProjectToolchainProposalEventListener(ProjectToolchainProposalService projectToolchainProposalService,
                                                 ToolchainProperties toolchainProperties,
                                                 @Qualifier(ToolchainAsyncConfig.TOOLCHAIN_INSTALL_EXECUTOR)
                                                 TaskExecutor toolchainInstallExecutor) {
        this.projectToolchainProposalService = projectToolchainProposalService;
        this.toolchainProperties = toolchainProperties;
        this.toolchainInstallExecutor = toolchainInstallExecutor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSharedProjectConnected(SharedProjectConnectedEvent sharedProjectConnectedEvent) {
        if (!toolchainProperties.proposeOnConnect()) {
            return;
        }
        try {
            toolchainInstallExecutor.execute(() ->
                    projectToolchainProposalService.proposeToolchainsForConnectedProject(sharedProjectConnectedEvent));
        } catch (TaskRejectedException queueFull) {
            LOGGER.warn("Project {}: toolchain proposal skipped (queue full)", sharedProjectConnectedEvent.sharedProjectId());
        }
    }
}
