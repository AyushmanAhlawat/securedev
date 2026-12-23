package com.securedev.backend.editor;

import java.util.List;

/** Editor settings and the workspace view state as the browser sends and gets them (paths and numbers only). */
public final class EditorResponses {

    private EditorResponses() {
    }

    public record EditorSettingsResponse(boolean autosave) {
    }

    public record UpdateEditorSettingsRequest(Boolean autosave) {
    }

    /**
     * @param line      cursor line (1-based)
     * @param column    cursor column (1-based)
     * @param scrollTop the editor's scroll position in pixels
     */
    public record OpenTab(String path, Integer line, Integer column, Integer scrollTop) {
    }

    /**
     * @param sidebar      "files" or "changes"
     * @param bottomTab    "terminal", "services", "setup", "preview" or "packages"
     * @param bottomHidden the bottom panel is folded away
     */
    public record PanelLayout(String sidebar, String bottomTab, Boolean bottomHidden) {
    }

    /** activePath must be one of the tabs (or null). */
    public record WorkspaceViewStateDto(List<OpenTab> tabs, String activePath, PanelLayout panel) {
    }
}
