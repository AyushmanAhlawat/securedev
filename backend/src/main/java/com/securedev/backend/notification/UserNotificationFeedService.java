package com.securedev.backend.notification;

import com.securedev.backend.notification.dto.NotificationFeedResponse;
import com.securedev.backend.notification.dto.UnreadNotificationCountResponse;

/** The caller's notification feed across every project they are a member or owner of. */
public interface UserNotificationFeedService {

    /**
     * @param beforeId null for the newest page
     * @param limit    1–50 (null = 20)
     * @throws org.springframework.web.server.ResponseStatusException 400 for a bad limit or beforeId
     */
    NotificationFeedResponse getNotificationFeed(Long actingUserAccountId, Long beforeId, Integer limit);

    UnreadNotificationCountResponse getUnreadNotificationCount(Long actingUserAccountId);

    /** Marks everything up to upToId read in each of the caller's projects (markers only move forward). */
    UnreadNotificationCountResponse markNotificationsRead(Long actingUserAccountId, Long upToId);

    /** Home dashboard: unread updates per project the user can open (project id → count). */
    java.util.Map<Long, Long> getUnreadCountsByProject(Long actingUserAccountId);
}
