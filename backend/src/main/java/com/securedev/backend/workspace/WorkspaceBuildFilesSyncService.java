package com.securedev.backend.workspace;

/** Keeps folder members' existing workspaces in line with the project's read-only build files. */
public interface WorkspaceBuildFilesSyncService {

    /**
     * Re-applies folder + build files to every READY folder-member workspace of the project (under each
     * workspace's git lock). Failures are logged per workspace and never thrown.
     *
     * @return the number of workspaces updated
     */
    int applyBuildFilesToMemberWorkspaces(Long sharedProjectId);
}
