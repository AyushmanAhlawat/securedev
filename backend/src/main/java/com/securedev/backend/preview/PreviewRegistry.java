package com.securedev.backend.preview;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/** The open previews of this server instance. */
public interface PreviewRegistry {

    Optional<OpenPreview> findPreview(String previewId);

    Optional<OpenPreview> findWorkspacePreview(String workspaceId, int port);

    List<OpenPreview> listWorkspacePreviews(String workspaceId);

    List<OpenPreview> listProjectPreviews(Long sharedProjectId);

    /**
     * The workspace's preview of this port, or a new one from the supplier if fewer than {@code maxPerWorkspace} are
     * open (atomic per workspace).
     *
     * @return empty if the limit is reached
     */
    Optional<OpenPreviewResult> findOrOpen(String workspaceId, int port, int maxPerWorkspace, Supplier<OpenPreview> newPreview);

    /** @return the removed preview, if it was open */
    Optional<OpenPreview> remove(String previewId);

    record OpenPreviewResult(OpenPreview openPreview, boolean newlyOpened) {
    }
}
