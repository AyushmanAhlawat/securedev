package com.securedev.backend.preview.dto;

/** POST /api/v1/workspaces/{id}/previews: the port the dev server listens on inside the workspace. */
public record PreviewOpenRequest(Integer port) {
}
