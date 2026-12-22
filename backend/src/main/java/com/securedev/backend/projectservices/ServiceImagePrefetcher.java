package com.securedev.backend.projectservices;

import com.securedev.backend.config.ToolchainAsyncConfig;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * After the owner confirms services, pulls their images (server-side, by digest) in the background, so the first
 * terminal of a workspace does not wait for a large download. A failure is retried when a workspace starts.
 */
@Component
public class ServiceImagePrefetcher {

    private static final Logger LOGGER = LoggerFactory.getLogger(ServiceImagePrefetcher.class);

    private final ProjectServicesProperties projectServicesProperties;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final TaskExecutor backgroundExecutor;

    public ServiceImagePrefetcher(ProjectServicesProperties projectServicesProperties,
                                  WorkspaceContainerRuntime workspaceContainerRuntime,
                                  @Qualifier(ToolchainAsyncConfig.TOOLCHAIN_INSTALL_EXECUTOR) TaskExecutor backgroundExecutor) {
        this.projectServicesProperties = projectServicesProperties;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.backgroundExecutor = backgroundExecutor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onProjectServicesConfirmed(ProjectServicesConfirmedEvent projectServicesConfirmedEvent) {
        if (!projectServicesProperties.prefetchImages()) {
            return;
        }
        try {
            backgroundExecutor.execute(() -> projectServicesConfirmedEvent.images().forEach(this::pull));
        } catch (TaskRejectedException queueFull) {
            LOGGER.warn("Project {}: service images not prefetched (queue full)", projectServicesConfirmedEvent.sharedProjectId());
        }
    }

    private void pull(String image) {
        ProjectServicesProperties.ApprovedServiceImage approvedImage = projectServicesProperties.approvedImages().get(image);
        if (approvedImage == null) {
            return;
        }
        try {
            workspaceContainerRuntime.ensureImagePresent(
                    ProjectServicesProperties.ApprovedServiceImage.repositoryOf(image) + "@" + approvedImage.digest());
            LOGGER.info("Service image {} is present", image);
        } catch (WorkspaceContainerRuntimeException pullFailure) {
            LOGGER.warn("Service image {} not prefetched: {}", image, pullFailure.getMessage());
        }
    }
}
