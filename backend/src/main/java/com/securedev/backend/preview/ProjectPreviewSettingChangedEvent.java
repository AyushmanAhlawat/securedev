package com.securedev.backend.preview;

/** The owner turned app preview on or off (published inside the change's transaction). */
public record ProjectPreviewSettingChangedEvent(Long sharedProjectId, boolean previewEnabled) {
}
