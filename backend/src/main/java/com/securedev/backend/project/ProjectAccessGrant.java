package com.securedev.backend.project;

import java.util.List;

/**
 * What a user may do in one project (result of an access check).
 *
 * @param sharedFolderPath  null = whole project, otherwise the only allowed folder (e.g. "src")
 * @param readOnlyFileNames root-level build files a FOLDER member may read but never save or commit
 *                          (always empty for whole-project access)
 */
public record ProjectAccessGrant(
        Long sharedProjectId,
        Long userAccountId,
        ProjectMemberRole projectMemberRole,
        String sharedFolderPath,
        List<String> readOnlyFileNames
) {

    public ProjectAccessGrant {
        readOnlyFileNames = sharedFolderPath == null || readOnlyFileNames == null ? List.of() : List.copyOf(readOnlyFileNames);
    }

    /** No read-only build files. */
    public ProjectAccessGrant(Long sharedProjectId, Long userAccountId, ProjectMemberRole projectMemberRole,
                              String sharedFolderPath) {
        this(sharedProjectId, userAccountId, projectMemberRole, sharedFolderPath, List.of());
    }

    /**
     * Is this workspace-relative path inside the WRITABLE scope?
     * "src" allows "src" and "src/App.java" but NOT "srcOld/x" (checks whole segments).
     * The root ("" or null) is allowed so the explorer can show the path down to the shared folder.
     */
    public boolean allowsPath(String normalizedRelativePath) {
        if (sharedFolderPath == null) {
            return true;
        }
        if (normalizedRelativePath == null || normalizedRelativePath.isEmpty()) {
            return true;
        }
        return normalizedRelativePath.equals(sharedFolderPath)
                || normalizedRelativePath.startsWith(sharedFolderPath + "/");
    }

    /** A build file shared read-only with this folder member (exact root-level name). */
    public boolean isReadOnlyPath(String normalizedRelativePath) {
        return normalizedRelativePath != null && readOnlyFileNames.contains(normalizedRelativePath);
    }

    /** Writable scope, or a read-only build file. */
    public boolean allowsReadPath(String normalizedRelativePath) {
        return allowsPath(normalizedRelativePath) || isReadOnlyPath(normalizedRelativePath);
    }

    public boolean isOwner() {
        return projectMemberRole == ProjectMemberRole.OWNER;
    }
}
