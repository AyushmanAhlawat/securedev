package com.securedev.backend.message;

import com.securedev.backend.alert.AlertSeverity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Feature M: one message; its content lives only here (recipients' inbox rows hold the subject and point here).
 * Direct messages between exactly two members share a {@code directKey} ("lowId:highId"): that is the conversation.
 */
@Entity
@Table(name = "messages")
public class Message {

    public static final int MAX_SUBJECT_LENGTH = 160;
    public static final int MAX_BODY_LENGTH = 4000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "message_id")
    private Long messageId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "sender_user_account_id", updatable = false)
    private Long senderUserAccountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "message_level", nullable = false, length = 10, updatable = false)
    private AlertSeverity level;

    @Enumerated(EnumType.STRING)
    @Column(name = "audience_kind", nullable = false, length = 10, updatable = false)
    private MessageAudience audience;

    @Column(name = "shared_project_id", updatable = false)
    private Long sharedProjectId;

    @Column(name = "direct_key", length = 41, updatable = false)
    private String directKey;

    @Column(name = "subject", nullable = false, length = MAX_SUBJECT_LENGTH, updatable = false)
    private String subject;

    @Column(name = "body", length = MAX_BODY_LENGTH, updatable = false)
    private String body;

    @Column(name = "reply_to_message_id", updatable = false)
    private Long replyToMessageId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected Message() {
    }

    public Message(Long companyId, Long senderUserAccountId, AlertSeverity level, MessageAudience audience,
                   Long sharedProjectId, String directKey, String subject, String body, Long replyToMessageId,
                   Instant createdAt) {
        this.companyId = companyId;
        this.senderUserAccountId = senderUserAccountId;
        this.level = level;
        this.audience = audience;
        this.sharedProjectId = sharedProjectId;
        this.directKey = directKey;
        this.subject = subject;
        this.body = body;
        this.replyToMessageId = replyToMessageId;
        this.createdAt = createdAt;
    }

    /** The conversation key of two members (order-independent). */
    public static String directKeyOf(Long oneUserAccountId, Long otherUserAccountId) {
        return Math.min(oneUserAccountId, otherUserAccountId) + ":" + Math.max(oneUserAccountId, otherUserAccountId);
    }

    public Long getMessageId() { return messageId; }
    public Long getCompanyId() { return companyId; }
    public Long getSenderUserAccountId() { return senderUserAccountId; }
    public AlertSeverity getLevel() { return level; }
    public MessageAudience getAudience() { return audience; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public String getDirectKey() { return directKey; }
    public String getSubject() { return subject; }
    public String getBody() { return body; }
    public Long getReplyToMessageId() { return replyToMessageId; }
    public Instant getCreatedAt() { return createdAt; }
}
