package com.securedev.backend.notification;

import com.securedev.backend.company.TenantRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Database access for ProjectNotificationChangedPath. Used only inside the notification package; never exposed. */
public interface ProjectNotificationChangedPathRepository
        extends TenantRepository<ProjectNotificationChangedPath, Long> {

    /** How many changed paths of the notification are in the folder (the folder itself or below it). */
    @Query("""
            SELECT COUNT(p) FROM ProjectNotificationChangedPath p
            WHERE p.companyId = :companyId
              AND p.projectNotificationId = :projectNotificationId
              AND (p.changedPath = :folderPath OR p.changedPath LIKE :folderPrefixPattern ESCAPE '!')
            """)
    long countInFolder(@Param("companyId") Long companyId,
                       @Param("projectNotificationId") Long projectNotificationId,
                       @Param("folderPath") String folderPath,
                       @Param("folderPrefixPattern") String folderPrefixPattern);
}
