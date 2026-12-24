package com.securedev.backend.message;

import com.securedev.backend.company.AllCompanies;
import com.securedev.backend.company.TenantRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Feature M: keyset pages (newest first, message_id below the cursor) on indexed columns only. */
public interface MessageRepository extends TenantRepository<Message, Long> {

    Optional<Message> findByCompanyIdAndMessageId(Long companyId, Long messageId);

    List<Message> findAllByCompanyIdAndMessageIdIn(Long companyId, Collection<Long> messageIds);

    @Query("""
            SELECT m FROM Message m WHERE m.companyId = :companyId AND m.senderUserAccountId = :sender
              AND (:cursor IS NULL OR m.messageId < :cursor) ORDER BY m.messageId DESC
            """)
    List<Message> findSentPage(@Param("companyId") Long companyId, @Param("sender") Long sender,
                               @Param("cursor") Long cursor, Pageable pageable);

    @Query("""
            SELECT m FROM Message m WHERE m.companyId = :companyId AND m.sharedProjectId = :projectId
              AND m.audience = com.securedev.backend.message.MessageAudience.PROJECT
              AND (:cursor IS NULL OR m.messageId < :cursor) ORDER BY m.messageId DESC
            """)
    List<Message> findChannelPage(@Param("companyId") Long companyId, @Param("projectId") Long projectId,
                                  @Param("cursor") Long cursor, Pageable pageable);

    @Query("""
            SELECT m FROM Message m WHERE m.companyId = :companyId AND m.directKey = :directKey
              AND (:cursor IS NULL OR m.messageId < :cursor) ORDER BY m.messageId DESC
            """)
    List<Message> findDirectPage(@Param("companyId") Long companyId, @Param("directKey") String directKey,
                                 @Param("cursor") Long cursor, Pageable pageable);

    /** Has {@code sender} ever written to the conversation (the recipient "replied": the rank limit ends)? */
    boolean existsByCompanyIdAndDirectKeyAndSenderUserAccountId(Long companyId, String directKey, Long sender);

    /** Retention: messages older than securedev.messages.retention (their inbox rows go with them, FK cascade). */
    @AllCompanies("Daily retention job: messages older than the retention, every company")
    @Modifying
    @Query("DELETE FROM Message m WHERE m.createdAt < :cutoff")
    int deleteCreatedBefore(@Param("cutoff") Instant cutoff);
}
