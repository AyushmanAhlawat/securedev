package com.securedev.backend.preview.dto;

import java.util.List;

/**
 * GET /api/v1/workspaces/{id}/previews (the workspace's own user). Socket tables only: never process command
 * lines or env.
 *
 * @param containerRunning false: the workspace container is stopped, so nothing listens
 */
public record WorkspacePreviewsResponse(String workspaceId, boolean previewEnabled, boolean containerRunning,
                                        List<PreviewStatusResponse> previews, List<ListeningPortResponse> listeningPorts) {
}
