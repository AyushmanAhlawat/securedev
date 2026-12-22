package com.securedev.backend.notification;

import com.securedev.backend.notification.dto.AnnouncementResponse;
import com.securedev.backend.notification.dto.CreateAnnouncementRequest;
import com.securedev.backend.user.CurrentUserProvider;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Owner posts and deletes; everyone in the project reads. */
@RestController
@RequestMapping("/api/v1/projects/{sharedProjectId}/announcements")
public class ProjectAnnouncementController {

    private final ProjectAnnouncementService projectAnnouncementService;
    private final CurrentUserProvider currentUserProvider;

    public ProjectAnnouncementController(ProjectAnnouncementService projectAnnouncementService,
                                         CurrentUserProvider currentUserProvider) {
        this.projectAnnouncementService = projectAnnouncementService;
        this.currentUserProvider = currentUserProvider;
    }

    /** POST {"title":"...","body":"..."} → 201. */
    @PostMapping
    public ResponseEntity<AnnouncementResponse> postAnnouncement(
            @PathVariable Long sharedProjectId,
            @Valid @RequestBody CreateAnnouncementRequest createAnnouncementRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(projectAnnouncementService.postAnnouncement(
                currentUserProvider.getCurrentUserAccountId(), sharedProjectId, createAnnouncementRequest));
    }

    @GetMapping
    public ResponseEntity<List<AnnouncementResponse>> listAnnouncements(@PathVariable Long sharedProjectId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(projectAnnouncementService
                .listAnnouncements(currentUserProvider.getCurrentUserAccountId(), sharedProjectId));
    }

    /** DELETE …/announcements/{announcementId} → 204. */
    @DeleteMapping("/{announcementId}")
    public ResponseEntity<Void> deleteAnnouncement(@PathVariable Long sharedProjectId,
                                                   @PathVariable Long announcementId) {
        projectAnnouncementService.deleteAnnouncement(
                currentUserProvider.getCurrentUserAccountId(), sharedProjectId, announcementId);
        return ResponseEntity.noContent().build();
    }
}
