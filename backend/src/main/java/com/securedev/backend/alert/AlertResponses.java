package com.securedev.backend.alert;

import java.time.Instant;
import java.util.List;

public final class AlertResponses {

    private AlertResponses() {
    }

    public record AlertResponse(Long alertId, String type, String severity, String title, String body,
                                String link, Long projectId, Instant createdAt, boolean read) {

        static AlertResponse from(Alert alert) {
            return new AlertResponse(alert.getAlertId(), alert.getAlertType().name(), alert.getSeverity().name(),
                    alert.getTitle(), alert.getBody(), alert.getLinkRoute(), alert.getSharedProjectId(),
                    alert.getCreatedAt(), alert.getReadAt() != null);
        }
    }

    public record AlertPageResponse(List<AlertResponse> items, Long nextBeforeId) {
    }

    public record UnreadAlertCountResponse(long unreadCount) {
    }
}
