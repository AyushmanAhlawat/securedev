package com.securedev.backend.home;

import com.securedev.backend.notification.dto.NotificationFeedItemResponse;

import java.time.Instant;
import java.util.List;

/** Home dashboard: one answer with everything Home shows, already filtered for the signed-in member. */
public final class HomeResponses {

    private HomeResponses() {
    }

    public record HomeResponse(ResumeResponse resume, List<HomeProjectResponse> projects,
                               List<NotificationFeedItemResponse> updates, long unreadUpdates, long unreadAlerts,
                               List<ActivityResponse> myActivity, List<ActivityResponse> teamActivity,
                               AdminSummaryResponse admin) {
    }

    /** The member's most recently used workspace they can still open. */
    public record ResumeResponse(String workspaceId, Long projectId, String projectName, String workspaceStatus,
                                 Instant lastActiveAt) {
    }

    /**
     * @param member          false only for projects.manage holders looking at a project they are not in
     * @param myRole          OWNER or MEMBER (null when not a member)
     * @param folder          null = whole project
     * @param workspaceStatus NONE, PREPARING, READY, RUNNING, STOPPED or FAILED
     * @param commitsBehind   null when unknown (no ready workspace, or git did not answer)
     * @param lastTestStatus  Feature T: my workspace's newest test run (RUNNING, PASSED, FAILED, TIMED_OUT); null: none
     * @param memberCount     only for people who manage the project's access
     */
    public record HomeProjectResponse(Long projectId, String name, String defaultBranch, String status, boolean member,
                                      String myRole, String folder, boolean readOnly, String workspaceId,
                                      String workspaceStatus, Integer commitsBehind, String lastTestStatus,
                                      long unreadUpdates,
                                      Long memberCount, boolean canManageAccess) {
    }

    /** No file paths, no content: what, where, who, when. */
    public record ActivityResponse(Long id, String type, Long projectId, String projectName, String actorName,
                                   Instant occurredAt) {
    }

    /** Feature M: a keyset page of recent activity (newest first). */
    public record ActivityPageResponse(List<ActivityResponse> items, String nextCursor) {
    }

    public record AdminSummaryResponse(long memberCount, long pendingInvites, boolean githubConnected,
                                       long projectCount) {
    }

    /**
     * Project page: the project as Home lists it, plus the project permissions the member holds there (the page shows
     * a section only when the server would serve it).
     */
    public record ProjectOverviewResponse(HomeProjectResponse project, List<String> permissions) {
    }
}
