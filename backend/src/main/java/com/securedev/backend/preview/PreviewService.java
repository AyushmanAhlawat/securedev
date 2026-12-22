package com.securedev.backend.preview;

import com.securedev.backend.preview.dto.PreviewOpenedResponse;
import com.securedev.backend.preview.dto.WorkspacePreviewsResponse;

import java.util.Collection;
import java.util.Optional;

/** App previews of a workspace: only its own user opens, sees and closes them. */
public interface PreviewService {

    /**
     * Opens (or reuses) the preview of {@code port} and issues a one-time ticket.
     *
     * @throws org.springframework.web.server.ResponseStatusException 400 port outside 1024-65535 or a project
     *         service's port, 403 preview turned off, 404 not the caller's workspace, 409 limit reached
     */
    PreviewOpenedResponse openPreview(Long actingUserAccountId, String workspaceId, Integer port);

    WorkspacePreviewsResponse listPreviews(Long actingUserAccountId, String workspaceId);

    /** @throws org.springframework.web.server.ResponseStatusException 404 no open preview on that port */
    void closePreview(Long actingUserAccountId, String workspaceId, int port);

    /** Preview origin: the cookie of a request to {@code previewId}'s host. */
    PreviewAuthorization authorizeOriginRequest(String previewId, Collection<String> cookieValues);

    /** Preview origin: a valid ticket for exactly this preview becomes a cookie value. */
    Optional<String> exchangeTicket(String previewId, String ticket);

    /** @return how many were closed (audited with the fixed reason) */
    int closeWorkspacePreviews(String workspaceId, String safeReason);

    int closeProjectPreviews(Long sharedProjectId, String safeReason);

    /** The owner's switch changed: off closes the project's previews (their cookies answer 403 while it stays off). */
    void onPreviewSettingChanged(Long sharedProjectId, boolean previewEnabled);

    /** Forward time: the port belongs to one of the project's confirmed services now (cached for a few seconds). */
    boolean isProjectServicePort(OpenPreview openPreview);

    /** One forwarded request or WebSocket (counts it, keeps the workspace from idling). */
    void recordPreviewRequest(OpenPreview openPreview);

    /** Bytes sent to the browser (counts them; PREVIEW_HIGH_VOLUME once per window above the limit). */
    void recordPreviewBytesServed(OpenPreview openPreview, long servedBytes);
}
