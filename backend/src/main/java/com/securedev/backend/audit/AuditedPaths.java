package com.securedev.backend.audit;

/**
 * Feature C2 (G4): the only form in which a user's file path goes into an audit entry (file operations and access
 * denied on them): control characters removed, at most 256 characters. Never content.
 */
public final class AuditedPaths {

    static final int MAX_AUDITED_PATH_CHARS = 256;

    private AuditedPaths() {
    }

    public static String of(String workspaceRelativePath) {
        if (workspaceRelativePath == null) {
            return "";
        }
        StringBuilder auditedPath = new StringBuilder(Math.min(workspaceRelativePath.length(), MAX_AUDITED_PATH_CHARS));
        for (int index = 0; index < workspaceRelativePath.length() && auditedPath.length() < MAX_AUDITED_PATH_CHARS;
             index++) {
            char character = workspaceRelativePath.charAt(index);
            if (!Character.isISOControl(character)) {
                auditedPath.append(character);
            }
        }
        return auditedPath.toString();
    }
}
