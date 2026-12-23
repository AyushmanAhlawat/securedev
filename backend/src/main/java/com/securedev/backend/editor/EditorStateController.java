package com.securedev.backend.editor;

import com.securedev.backend.editor.EditorResponses.EditorSettingsResponse;
import com.securedev.backend.editor.EditorResponses.UpdateEditorSettingsRequest;
import com.securedev.backend.editor.EditorResponses.WorkspaceViewStateDto;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The member's editor settings, and their view state of one of their workspaces. */
@RestController
public class EditorStateController {

    private final EditorStateService editorStateService;

    public EditorStateController(EditorStateService editorStateService) {
        this.editorStateService = editorStateService;
    }

    @GetMapping("/api/v1/me/editor-settings")
    public EditorSettingsResponse getMySettings() {
        return editorStateService.getMySettings();
    }

    @PutMapping("/api/v1/me/editor-settings")
    public EditorSettingsResponse changeMySettings(@RequestBody UpdateEditorSettingsRequest request) {
        return editorStateService.changeMySettings(request.autosave());
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/view-state")
    public ResponseEntity<WorkspaceViewStateDto> getViewState(@PathVariable String workspaceId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(editorStateService.getViewState(workspaceId));
    }

    @PutMapping("/api/v1/workspaces/{workspaceId}/view-state")
    public WorkspaceViewStateDto saveViewState(@PathVariable String workspaceId, @RequestBody WorkspaceViewStateDto viewState) {
        return editorStateService.saveViewState(workspaceId, viewState);
    }
}
