package com.securedev.backend.notification;

import com.securedev.backend.notification.dto.MarkNotificationsReadRequest;
import com.securedev.backend.notification.dto.NotificationFeedResponse;
import com.securedev.backend.notification.dto.UnreadNotificationCountResponse;
import com.securedev.backend.user.CurrentUserProvider;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in user's notifications (the browser polls every 60 s). Never cached. */
@RestController
@RequestMapping("/api/v1/me/notifications")
public class UserNotificationFeedController {

    private final UserNotificationFeedService userNotificationFeedService;
    private final CurrentUserProvider currentUserProvider;

    public UserNotificationFeedController(UserNotificationFeedService userNotificationFeedService,
                                          CurrentUserProvider currentUserProvider) {
        this.userNotificationFeedService = userNotificationFeedService;
        this.currentUserProvider = currentUserProvider;
    }

    /** GET ?beforeId=&limit= (1–50, default 20), newest first. */
    @GetMapping
    public ResponseEntity<NotificationFeedResponse> getNotificationFeed(
            @RequestParam(name = "beforeId", required = false) Long beforeId,
            @RequestParam(name = "limit", required = false) Integer limit) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(userNotificationFeedService
                .getNotificationFeed(currentUserProvider.getCurrentUserAccountId(), beforeId, limit));
    }

    @GetMapping("/unread-count")
    public ResponseEntity<UnreadNotificationCountResponse> getUnreadNotificationCount() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(userNotificationFeedService
                .getUnreadNotificationCount(currentUserProvider.getCurrentUserAccountId()));
    }

    /** POST {"upToId": 42} → the new unread count. */
    @PostMapping("/read")
    public UnreadNotificationCountResponse markNotificationsRead(
            @Valid @RequestBody MarkNotificationsReadRequest markNotificationsReadRequest) {
        return userNotificationFeedService.markNotificationsRead(
                currentUserProvider.getCurrentUserAccountId(), markNotificationsReadRequest.upToId());
    }
}
