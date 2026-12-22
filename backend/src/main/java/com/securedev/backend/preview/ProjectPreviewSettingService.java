package com.securedev.backend.preview;

import com.securedev.backend.preview.dto.ProjectPreviewSettingResponse;

/** The per-project app preview switch (decision 3): off by default, changed by the owner only. */
public interface ProjectPreviewSettingService {

    /** Any member of the project. */
    ProjectPreviewSettingResponse getPreviewSetting(Long actingUserAccountId, Long sharedProjectId);

    /**
     * Owner only (403 otherwise); audited PREVIEW_SETTING_CHANGED when it changes. Turning it off closes the project's
     * open previews.
     */
    ProjectPreviewSettingResponse setPreviewEnabled(Long actingUserAccountId, Long sharedProjectId, boolean previewEnabled);

    boolean isPreviewEnabled(Long sharedProjectId);
}
