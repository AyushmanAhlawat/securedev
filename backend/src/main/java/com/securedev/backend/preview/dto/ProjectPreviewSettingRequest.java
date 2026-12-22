package com.securedev.backend.preview.dto;

/** PUT /api/v1/projects/{id}/preview-settings (owner only). */
public record ProjectPreviewSettingRequest(Boolean previewEnabled) {
}
