package com.securedev.backend.preview;

/** What a preview ticket or cookie allows: exactly one user's preview of one port of one workspace. */
public record PreviewGrant(String previewId, Long companyId, Long userAccountId, String workspaceId, Long sharedProjectId,
                           int port) {
}
