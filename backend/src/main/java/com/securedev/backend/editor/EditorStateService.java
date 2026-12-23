package com.securedev.backend.editor;

import com.securedev.backend.editor.EditorResponses.EditorSettingsResponse;
import com.securedev.backend.editor.EditorResponses.WorkspaceViewStateDto;

/**
 * The member's editor settings (autosave) and, per workspace, where they left off: open tab paths, active tab,
 * cursor/scroll positions, panel layout. Stored on the server; never file content.
 */
public interface EditorStateService {

    EditorSettingsResponse getMySettings();

    EditorSettingsResponse changeMySettings(Boolean autosave);

    /** Paths the member may no longer see (scope changed, hidden) are left out quietly. */
    WorkspaceViewStateDto getViewState(String workspaceId);

    /** 400 for anything but paths the member may see and sane positions; replaces the stored state. */
    WorkspaceViewStateDto saveViewState(String workspaceId, WorkspaceViewStateDto viewState);
}
