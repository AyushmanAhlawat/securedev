package com.securedev.backend.runtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * J5.2: daily at 04:20, the previous builds of rebuilt SecureDev images (untagged, label securedev.image) are removed;
 * images in use, tagged images and service images (pinned by digest) are never touched.
 */
@Component
public class ImageHousekeepingJob {

    static final String SECUREDEV_IMAGE_LABEL = "securedev.image";
    private static final Logger LOGGER = LoggerFactory.getLogger(ImageHousekeepingJob.class);

    private final WorkspaceContainerRuntime workspaceContainerRuntime;

    public ImageHousekeepingJob(WorkspaceContainerRuntime workspaceContainerRuntime) {
        this.workspaceContainerRuntime = workspaceContainerRuntime;
    }

    @Scheduled(cron = "0 20 4 * * *")
    public void removeOldImageBuilds() {
        try {
            int removed = workspaceContainerRuntime.removeDanglingImages(SECUREDEV_IMAGE_LABEL);
            if (removed > 0) {
                LOGGER.info("Image housekeeping: {} old SecureDev image build(s) removed", removed);
            }
        } catch (RuntimeException dockerFailure) {
            LOGGER.warn("Image housekeeping failed ({})", dockerFailure.getClass().getSimpleName());
        }
    }
}
