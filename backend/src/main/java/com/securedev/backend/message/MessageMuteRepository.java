package com.securedev.backend.message;

import com.securedev.backend.company.TenantRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface MessageMuteRepository extends TenantRepository<MessageMute, Long> {

    List<MessageMute> findAllByCompanyIdAndUserAccountId(Long companyId, Long userAccountId);

    boolean existsByCompanyIdAndUserAccountIdAndKindAndTargetId(Long companyId, Long userAccountId, MessageMute.Kind kind,
                                                               Long targetId);

    /** Who among these recipients muted this sender or this project. */
    @Query("""
            SELECT m.userAccountId FROM MessageMute m WHERE m.companyId = :companyId AND m.userAccountId IN :recipients
              AND ((m.kind = com.securedev.backend.message.MessageMute.Kind.SENDER AND m.targetId = :sender)
                OR (m.kind = com.securedev.backend.message.MessageMute.Kind.PROJECT AND m.targetId = :projectId))
            """)
    List<Long> findMutedRecipients(@Param("companyId") Long companyId, @Param("recipients") Collection<Long> recipients,
                                   @Param("sender") Long sender, @Param("projectId") Long projectId);

    @Modifying
    @Query("""
            DELETE FROM MessageMute m WHERE m.companyId = :companyId AND m.userAccountId = :user AND m.kind = :kind
              AND m.targetId = :targetId
            """)
    int deleteMute(@Param("companyId") Long companyId, @Param("user") Long user, @Param("kind") MessageMute.Kind kind,
                   @Param("targetId") Long targetId);
}
