package com.securedev.backend.notification;

import com.securedev.backend.company.TenantRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Database access for ProjectNotification. Used only inside the notification package. */
public interface ProjectNotificationRepository extends TenantRepository<ProjectNotification, Long> {

    Optional<ProjectNotification> findByCompanyIdAndProjectNotificationId(Long companyId, Long projectNotificationId);

    boolean existsByCompanyIdAndSharedProjectIdAndNotificationTypeAndNewCommitId(Long companyId, Long sharedProjectId,
                                                                                 ProjectNotificationType notificationType,
                                                                                 String newCommitId);

    /** Newest first, ids below beforeId (null = from the newest). */
    @Query("""
            SELECT n FROM ProjectNotification n
            WHERE n.companyId = :companyId
              AND n.sharedProjectId IN :sharedProjectIds
              AND (:beforeId IS NULL OR n.projectNotificationId < :beforeId)
            ORDER BY n.projectNotificationId DESC
            """)
    List<ProjectNotification> findFeedPage(@Param("companyId") Long companyId,
                                           @Param("sharedProjectIds") Collection<Long> sharedProjectIds,
                                           @Param("beforeId") Long beforeId, Pageable pageable);

    List<ProjectNotification> findByCompanyIdAndSharedProjectIdAndNotificationTypeOrderByProjectNotificationIdDesc(
            Long companyId, Long sharedProjectId, ProjectNotificationType notificationType, Pageable pageable);

    /** Notifications after the marker that the user did not create themselves. */
    @Query("""
            SELECT COUNT(n) FROM ProjectNotification n
            WHERE n.companyId = :companyId
              AND n.sharedProjectId = :sharedProjectId
              AND n.projectNotificationId > :afterNotificationId
              AND (n.createdByUserAccountId IS NULL OR n.createdByUserAccountId <> :userAccountId)
            """)
    long countUnreadForUser(@Param("companyId") Long companyId,
                            @Param("sharedProjectId") Long sharedProjectId,
                            @Param("afterNotificationId") Long afterNotificationId,
                            @Param("userAccountId") Long userAccountId);
}
