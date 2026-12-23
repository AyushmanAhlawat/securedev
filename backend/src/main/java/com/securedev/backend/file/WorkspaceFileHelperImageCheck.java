package com.securedev.backend.file;

import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Feature C2: the backend refuses to start when a workspace image's file helper is missing or older than this backend
 * expects (image label securedev.files-helper, set from the same value the binary is built with). The base image must
 * be present; the Tauri image is checked when it is present.
 */
@Component
public class WorkspaceFileHelperImageCheck {

    static final String FILES_HELPER_LABEL = "securedev.files-helper";
    /** Raise together with FILES_HELPER_VERSION in docker/base/Dockerfile whenever the helper's protocol changes. */
    static final int REQUIRED_FILES_HELPER_VERSION = 3;

    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final WorkspaceRuntimeProperties workspaceRuntimeProperties;
    private final boolean fileHelperImageRequired;

    public WorkspaceFileHelperImageCheck(WorkspaceContainerRuntime workspaceContainerRuntime,
                                         WorkspaceRuntimeProperties workspaceRuntimeProperties,
                                         @Value("${securedev.files.require-helper-image:true}") boolean fileHelperImageRequired) {
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.workspaceRuntimeProperties = workspaceRuntimeProperties;
        this.fileHelperImageRequired = fileHelperImageRequired;
    }

    /** Throwing here stops the start-up. */
    @EventListener(ApplicationReadyEvent.class)
    public void requireCurrentFileHelper() {
        if (!fileHelperImageRequired) {
            return;
        }
        requireCurrentFileHelper(workspaceRuntimeProperties.baseImage(), true);
        requireCurrentFileHelper(workspaceRuntimeProperties.tauriImage(), false);
    }

    private void requireCurrentFileHelper(String imageName, boolean imageRequired) {
        Optional<String> helperVersion;
        try {
            if (!imageRequired && workspaceContainerRuntime.imageIdOf(imageName).isEmpty()) {
                return;
            }
            helperVersion = workspaceContainerRuntime.imageLabelOf(imageName, FILES_HELPER_LABEL);
        } catch (WorkspaceContainerRuntimeException dockerUnavailable) {
            throw new IllegalStateException("Cannot check the file helper of " + imageName + ": Docker is not available");
        }
        if (helperVersion.map(WorkspaceFileHelperImageCheck::versionNumber).orElse(-1) < REQUIRED_FILES_HELPER_VERSION) {
            throw new IllegalStateException("The image " + imageName + " has no file helper or an older one than "
                    + REQUIRED_FILES_HELPER_VERSION + "; rebuild it (docker/README.md)");
        }
    }

    private static int versionNumber(String label) {
        try {
            return Integer.parseInt(label.strip());
        } catch (NumberFormatException notANumber) {
            return -1;
        }
    }
}
