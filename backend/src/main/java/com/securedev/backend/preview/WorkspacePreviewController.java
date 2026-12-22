package com.securedev.backend.preview;

import com.securedev.backend.preview.dto.PreviewOpenRequest;
import com.securedev.backend.preview.dto.PreviewOpenedResponse;
import com.securedev.backend.preview.dto.WorkspacePreviewsResponse;
import com.securedev.backend.user.CurrentUserProvider;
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

/** A workspace's app previews: its own user only. Never cached. */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/previews")
public class WorkspacePreviewController {

    private final PreviewService previewService;
    private final CurrentUserProvider currentUserProvider;

    public WorkspacePreviewController(PreviewService previewService, CurrentUserProvider currentUserProvider) {
        this.previewService = previewService;
        this.currentUserProvider = currentUserProvider;
    }

    @PostMapping
    public ResponseEntity<PreviewOpenedResponse> openPreview(@PathVariable String workspaceId,
                                                             @RequestBody(required = false) PreviewOpenRequest previewOpenRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(previewService.openPreview(currentUserProvider.getCurrentUserAccountId(), workspaceId,
                        previewOpenRequest == null ? null : previewOpenRequest.port()));
    }

    @GetMapping
    public ResponseEntity<WorkspacePreviewsResponse> listPreviews(@PathVariable String workspaceId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(previewService.listPreviews(currentUserProvider.getCurrentUserAccountId(), workspaceId));
    }

    @DeleteMapping("/{port}")
    public ResponseEntity<Void> closePreview(@PathVariable String workspaceId, @PathVariable int port) {
        previewService.closePreview(currentUserProvider.getCurrentUserAccountId(), workspaceId, port);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
