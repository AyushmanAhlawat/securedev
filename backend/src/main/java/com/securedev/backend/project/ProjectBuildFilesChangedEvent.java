package com.securedev.backend.project;

/** Published after the owner changed the build files (committed): existing member workspaces get them re-applied. */
public record ProjectBuildFilesChangedEvent(Long sharedProjectId) {
}
