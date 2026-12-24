package com.securedev.backend.alert;

import com.securedev.backend.access.Permission;
import com.securedev.backend.alert.AlertResponses.AlertPageResponse;
import com.securedev.backend.alert.AlertResponses.UnreadAlertCountResponse;

import java.util.Collection;
import java.util.Set;

/** Home dashboard: personal alerts. Raised by event hooks (never by polling); each recipient gets their own row. */
public interface AlertService {

    /** Stored in its own transaction, in that company; removed members and duplicates are skipped. */
    void raise(Long companyId, AlertType alertType, Collection<Long> recipientUserAccountIds, Long sharedProjectId,
               String title, String body, String linkRoute);

    /** Members (not removed) whose role holds any of these permissions. */
    Set<Long> holdersOf(Long companyId, Permission... anyOf);

    /** Members who hold this permission in this project (membership, or projects.manage). */
    Set<Long> projectHoldersOf(Long companyId, Long sharedProjectId, Permission permission);

    /** Everyone with access to this project. */
    Set<Long> projectMembersOf(Long companyId, Long sharedProjectId);

    /** The signed-in member's alerts, newest first (at most 100 per page). */
    AlertPageResponse listMine(Long beforeId, Integer limit, boolean unreadOnly, Set<AlertSeverity> severities);

    UnreadAlertCountResponse unreadCountMine();

    UnreadAlertCountResponse markRead(Long alertId);

    UnreadAlertCountResponse markAllRead();

    /** Retention: system alerts older than securedev.alerts.retention (90 days) go. */
    int deleteExpired();
}
