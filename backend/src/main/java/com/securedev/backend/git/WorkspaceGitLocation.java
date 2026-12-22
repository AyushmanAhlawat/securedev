package com.securedev.backend.git;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Where one workspace's git data and files live. The work tree holds NO .git entry: every git command
 * gets both paths through GIT_DIR / GIT_WORK_TREE, so nothing in the browsable folder can change git's config.
 * Internal only: never send these paths to the browser or put them in logs.
 *
 * @param gitStorePath absolute path of the git directory, e.g. ".../git-workspace-stores/ws-1a2b3c4d.git"
 * @param workTreePath absolute path of the files the user works on, e.g. ".../workspaces/ws-1a2b3c4d"
 */
public record WorkspaceGitLocation(Path gitStorePath, Path workTreePath) {

    public WorkspaceGitLocation {
        gitStorePath = Objects.requireNonNull(gitStorePath, "gitStorePath").toAbsolutePath().normalize();
        workTreePath = Objects.requireNonNull(workTreePath, "workTreePath").toAbsolutePath().normalize();
    }
}
