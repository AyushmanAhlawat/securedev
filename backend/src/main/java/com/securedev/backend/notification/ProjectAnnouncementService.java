package com.securedev.backend.notification;

import com.securedev.backend.notification.dto.AnnouncementResponse;
import com.securedev.backend.notification.dto.CreateAnnouncementRequest;

import java.util.List;

/**
 * Plain-text announcements from the project owner. They appear in every member's feed as ANNOUNCEMENT.
 *
 * @throws org.springframework.web.server.ResponseStatusException (all methods) 404 if the caller is not in the
 *         project, 403 for a member posting or deleting, 400 for invalid text
 */
public interface ProjectAnnouncementService {

    /** Owner only; audited with the id only (never the text). */
    AnnouncementResponse postAnnouncement(Long actingUserAccountId, Long sharedProjectId,
                                          CreateAnnouncementRequest createAnnouncementRequest);

    /** Owner and members; newest first, at most 50. */
    List<AnnouncementResponse> listAnnouncements(Long actingUserAccountId, Long sharedProjectId);

    /** Owner only; the item disappears from every feed. */
    void deleteAnnouncement(Long actingUserAccountId, Long sharedProjectId, Long announcementId);
}
