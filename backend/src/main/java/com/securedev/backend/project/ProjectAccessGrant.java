package com.securedev.backend.project;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * What a user may do in one project (result of an access check).
 *
 * @param sharedFolderPath  null = whole project, otherwise the only allowed folder (e.g. "src")
 * @param readOnlyFileNames root-level build files a FOLDER member may read but never save or commit
 *                          (always empty for whole-project access)
 * @param canWriteCode      Feature O3: the role may change code here (PROJECT_CODE_WRITE); false = read-only (VIEWER)
 */
public record ProjectAccessGrant(
        Long sharedProjectId,
        Long userAccountId,
        ProjectMemberRole projectMemberRole,
        String sharedFolderPath,
        List<String> readOnlyFileNames,
        boolean canWriteCode
) {
    static final String READ_ONLY_MESSAGE = "Your role can view this project but not change it";


    public ProjectAccessGrant {
        readOnlyFileNames = sharedFolderPath == null || readOnlyFileNames == null ? List.of() : List.copyOf(readOnlyFileNames);
    }

    /** No read-only build files; may change code. */
    public ProjectAccessGrant(Long sharedProjectId, Long userAccountId, ProjectMemberRole projectMemberRole,
                              String sharedFolderPath) {
        this(sharedProjectId, userAccountId, projectMemberRole, sharedFolderPath, List.of(), true);
    }

    /**
     * Feature O3: every change to code (save, create, terminal, commit, push, pull request, discard, branch, setup,
     * preview) asks this first.
     *
     * @throws ResponseStatusException 403 for read-only access
     */
    public void requireCodeWrite() {
        if (!canWriteCode) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, READ_ONLY_MESSAGE);
        }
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
