package com.securedev.backend.preview;

import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

@Component
public class PreviewRegistryImpl implements PreviewRegistry {

    private final Map<String, OpenPreview> openPreviewsById = new ConcurrentHashMap<>();
    /** One lock object per workspace for the open limit. */
    private final Map<String, Object> workspaceLocks = new ConcurrentHashMap<>();

    @Override
    public Optional<OpenPreview> findPreview(String previewId) {
        return previewId == null ? Optional.empty() : Optional.ofNullable(openPreviewsById.get(previewId));
    }

    @Override
    public Optional<OpenPreview> findWorkspacePreview(String workspaceId, int port) {
        return listWorkspacePreviews(workspaceId).stream().filter(openPreview -> openPreview.port() == port).findFirst();
    }

    @Override
    public List<OpenPreview> listWorkspacePreviews(String workspaceId) {
        return openPreviewsById.values().stream()
                .filter(openPreview -> openPreview.workspaceId().equals(workspaceId))
                .sorted(Comparator.comparingInt(OpenPreview::port))
                .toList();
    }

    @Override
    public List<OpenPreview> listProjectPreviews(Long sharedProjectId) {
        return openPreviewsById.values().stream()
                .filter(openPreview -> openPreview.sharedProjectId().equals(sharedProjectId))
                .toList();
    }

    @Override
    public Optional<OpenPreviewResult> findOrOpen(String workspaceId, int port, int maxPerWorkspace,
                                                  Supplier<OpenPreview> newPreview) {
        synchronized (workspaceLocks.computeIfAbsent(workspaceId, ignored -> new Object())) {
            Optional<OpenPreview> existing = findWorkspacePreview(workspaceId, port);
            if (existing.isPresent()) {
                return Optional.of(new OpenPreviewResult(existing.get(), false));
            }
            if (listWorkspacePreviews(workspaceId).size() >= maxPerWorkspace) {
                return Optional.empty();
            }
            OpenPreview openPreview = newPreview.get();
            openPreviewsById.put(openPreview.previewId(), openPreview);
            return Optional.of(new OpenPreviewResult(openPreview, true));
        }
    }

    @Override
    public Optional<OpenPreview> remove(String previewId) {
        return previewId == null ? Optional.empty() : Optional.ofNullable(openPreviewsById.remove(previewId));
    }
}
