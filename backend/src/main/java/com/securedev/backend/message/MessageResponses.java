package com.securedev.backend.message;

import java.time.Instant;
import java.util.List;

/** Feature M: what the message endpoints answer. Cursors are opaque strings (today: the last row's id). */
public final class MessageResponses {

    private MessageResponses() {
    }

    /**
     * @param audience  USERS/PROJECT/COMPANY for messages, null for system alerts
     * @param copyLineLimit the project's copy limit for a project item, else null (the app's default applies)
     * @param watermark     the project's watermark setting for a project item, else null (the app's default: on)
     */
    public record InboxItemResponse(Long itemId, String kind, String level, String title, String body, String link,
                                    Long projectId, Long messageId, SenderResponse sender, String audience,
                                    Instant createdAt, boolean read, Integer copyLineLimit, Boolean watermark) {
    }

    public record SenderResponse(Long userId, String name) {
    }

    public record MessageResponse(Long messageId, String level, String audience, Long projectId, String subject,
                                  String body, SenderResponse sender, Instant createdAt, Integer copyLineLimit,
                                  Boolean watermark) {
    }

    public record Page<T>(List<T> items, String nextCursor) {
    }

    public record UnreadCountsResponse(long all, long critical, long important, long info) {
    }

    /** @param userIds for USERS; {@code replyToMessageId} answers the sender of a received message (USERS, INFO+) */
    public record SendMessageRequest(String level, String audience, Long projectId, List<Long> userIds, String subject,
                                     String body, Long replyToMessageId) {
    }

    /** What the signed-in member may send: levels per audience, the projects and people they can address. */
    public record ComposeOptionsResponse(List<String> companyLevels, List<String> projectLevels,
                                         List<ProjectOption> projects, List<RecipientOption> recipients) {
    }

    public record ProjectOption(Long projectId, String name, List<String> levels) {
    }

    /** @param higherRank INFO only, at most 3 a day until they answer (unless already in a conversation) */
    public record RecipientOption(Long userId, String name, String role, List<String> levels, boolean higherRank,
                                  Integer remainingToday) {
    }

    public record MutesResponse(List<Long> projectIds, List<Long> senderIds) {
    }
}
