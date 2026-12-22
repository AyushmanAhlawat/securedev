package com.securedev.backend.notification.dto;

import java.util.List;

/** Newest first. nextBeforeId: pass as beforeId for the next page (null = no more). */
public record NotificationFeedResponse(List<NotificationFeedItemResponse> items, Long nextBeforeId) {
}
