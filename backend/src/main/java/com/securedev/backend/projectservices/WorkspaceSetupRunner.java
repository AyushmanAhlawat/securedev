package com.securedev.backend.projectservices;

import com.securedev.backend.projectservices.dto.WorkspaceSetupLogResponse;

/**
 * Runs the owner-confirmed setup commands ONCE per workspace and confirmed version (decision 5): after the
 * workspace container first starts with that version, and again only after the owner confirms a new version.
 * As user dev, in /workspace, inside the workspace container (installs go through the package gateway), with an
 * overall time limit and a size-capped log. Status and duration are audited; the log never is.
 */
public interface WorkspaceSetupRunner {

    /**
     * Starts the setup in the background if this workspace has not run the confirmed version's setup yet (and it
     * has commands). Never blocks on the commands; never throws (failures are recorded on the run).
     *
     * @return true if a run was started
     */
    boolean startSetupIfNeeded(String workspaceId, Long sharedProjectId, String workspaceContainerId);

    /**
     * Feature C2, "run setup again": the confirmed version's setup as the next attempt, requested by the workspace's
     * user (the caller has checked access and the cooldown, and the container runs). Audits
     * WORKSPACE_SETUP_RERUN_REQUESTED before the run starts.
     */
    SetupRerunOutcome rerunSetup(String workspaceId, Long sharedProjectId, String workspaceContainerId,
                                 Long requestedByUserAccountId);

    /** Feature C2: NO_SETUP or ALREADY_RUNNING if a rerun could not start now; STARTED if it could. Changes nothing. */
    SetupRerunOutcome checkRerun(String workspaceId, Long sharedProjectId);

    /** The latest run (state NONE if none). The caller has checked access. */
    WorkspaceSetupLogResponse setupLog(String workspaceId);

    /** After a restart: runs still marked RUNNING never finish; marks them FAILED. */
    int failInterruptedSetupRuns();
}
