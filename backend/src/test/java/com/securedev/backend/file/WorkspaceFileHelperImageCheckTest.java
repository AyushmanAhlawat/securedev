package com.securedev.backend.file;

import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Feature C2 (d): the backend refuses to start with a missing or older file helper in a workspace image. */
class WorkspaceFileHelperImageCheckTest {

    private static final String LABEL = WorkspaceFileHelperImageCheck.FILES_HELPER_LABEL;
    private static final WorkspaceRuntimeProperties PROPERTIES = new WorkspaceRuntimeProperties(
            "unix:///var/run/docker.sock", "securedev-base:1", "securedev-base-tauri:1", 1.0, 1L << 30, 64,
            Duration.ofMinutes(30), 3, "workspaces", "caches", "toolchains", List.of());

    @Test
    void startsOnlyWithTheExpectedHelperVersionOrNewer() {
        FakeWorkspaceContainerRuntime runtime = new FakeWorkspaceContainerRuntime();
        WorkspaceFileHelperImageCheck check = new WorkspaceFileHelperImageCheck(runtime, PROPERTIES, true);

        assertThrows(IllegalStateException.class, check::requireCurrentFileHelper, "base image without the label");
        runtime.setImageLabel("securedev-base:1", LABEL, "1");
        assertThrows(IllegalStateException.class, check::requireCurrentFileHelper, "older helper (no self-test)");
        runtime.setImageLabel("securedev-base:1", LABEL, "not-a-number");
        assertThrows(IllegalStateException.class, check::requireCurrentFileHelper);

        String current = String.valueOf(WorkspaceFileHelperImageCheck.REQUIRED_FILES_HELPER_VERSION);
        String older = String.valueOf(WorkspaceFileHelperImageCheck.REQUIRED_FILES_HELPER_VERSION - 1);
        String newer = String.valueOf(WorkspaceFileHelperImageCheck.REQUIRED_FILES_HELPER_VERSION + 1);
        runtime.setImageLabel("securedev-base:1", LABEL, older);
        assertThrows(IllegalStateException.class, check::requireCurrentFileHelper, "the previous helper version");
        runtime.setImageLabel("securedev-base:1", LABEL, current);
        runtime.setImageLabel("securedev-base-tauri:1", LABEL, current);
        assertDoesNotThrow(check::requireCurrentFileHelper);
        runtime.setImageLabel("securedev-base-tauri:1", LABEL, older);
        assertThrows(IllegalStateException.class, check::requireCurrentFileHelper, "an older Tauri image too");
        runtime.setImageLabel("securedev-base:1", LABEL, newer);
        runtime.setImageLabel("securedev-base-tauri:1", LABEL, newer);
        assertDoesNotThrow(check::requireCurrentFileHelper, "a newer helper is fine");

        assertDoesNotThrow(new WorkspaceFileHelperImageCheck(new FakeWorkspaceContainerRuntime(), PROPERTIES, false)
                ::requireCurrentFileHelper, "switched off (Spring tests)");
    }
}
