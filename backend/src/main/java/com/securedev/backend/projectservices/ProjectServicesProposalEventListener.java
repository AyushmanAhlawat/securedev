package com.securedev.backend.projectservices;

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

/** After a project is connected (and committed), reads .securedev/services.yaml in the background (PROPOSED only). */
@Component
public class ProjectServicesProposalEventListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProjectServicesProposalEventListener.class);

    private final ProjectServicesProposalService projectServicesProposalService;
    private final TaskExecutor mirrorProposalExecutor;
    private final ProjectServicesProperties projectServicesProperties;

    /** The toolchain worker: it already does the "read the repo's config from the mirror" proposals. */
    public ProjectServicesProposalEventListener(ProjectServicesProposalService projectServicesProposalService,
                                                @Qualifier(ToolchainAsyncConfig.TOOLCHAIN_INSTALL_EXECUTOR)
                                                TaskExecutor mirrorProposalExecutor,
                                                ProjectServicesProperties projectServicesProperties) {
        this.projectServicesProposalService = projectServicesProposalService;
        this.mirrorProposalExecutor = mirrorProposalExecutor;
        this.projectServicesProperties = projectServicesProperties;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSharedProjectConnected(SharedProjectConnectedEvent sharedProjectConnectedEvent) {
        if (!projectServicesProperties.proposeOnConnect()) {
            return;
        }
        try {
            mirrorProposalExecutor.execute(() ->
                    projectServicesProposalService.proposeServicesForConnectedProject(sharedProjectConnectedEvent));
        } catch (TaskRejectedException queueFull) {
            LOGGER.warn("Project {}: services proposal skipped (queue full)", sharedProjectConnectedEvent.sharedProjectId());
        }
    }
}
