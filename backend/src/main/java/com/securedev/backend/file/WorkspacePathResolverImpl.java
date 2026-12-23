package com.securedev.backend.file;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.audit.AuditedPaths;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Set;

@Component
public class WorkspacePathResolverImpl implements WorkspacePathResolver {

    static final String BUILD_FILES_READ_ONLY_MESSAGE = "Build files are read-only for folder members";
    static final String NOT_SHARED_MESSAGE = "This path is not shared with you";
    static final String PATH_EXISTS_MESSAGE = "A file or folder with this name already exists";
    static final String PARENT_NOT_FOLDER_MESSAGE = "A part of this path is a file, not a folder";
    static final String WORKSPACE_FOLDER_MESSAGE = "The workspace folder itself can't be renamed or deleted";
    static final String SHARED_FOLDER_ROOT_MESSAGE = "Your shared folder itself can't be renamed or deleted";
    static final int MAX_SEGMENT_BYTES = 255;
    static final int MAX_PATH_BYTES = 1024;

    /**
     * Names never shown or opened, compared case-insensitively (".GIT" is ".git" on macOS/Windows disks).
     * node_modules (Feature I2): installed packages are private to the workspace's terminal, never browsed.
     */
    private static final Set<String> HIDDEN_ENTRY_NAMES = Set.of(".git", "node_modules");

    private final WorkspaceService workspaceService;
    private final CurrentUserProvider currentUserProvider;
    private final AuditService auditService;

    public WorkspacePathResolverImpl(WorkspaceService workspaceService, CurrentUserProvider currentUserProvider, AuditService auditService) {
        this.workspaceService = workspaceService;
        this.currentUserProvider = currentUserProvider;
        this.auditService = auditService;
    }

    @Override
    public WorkspaceAccessContext resolveWorkspaceAccess(String workspaceId) {
        WorkspaceAccessContext workspaceAccessContext = workspaceService.requireWorkspaceAccess(
                currentUserProvider.getCurrentUserAccountId(), workspaceId);
        try {
            Path realWorkspaceRootPath = workspaceAccessContext.workspaceDirectoryPath().toRealPath();
            return new WorkspaceAccessContext(
                    workspaceAccessContext.workspaceId(),
                    realWorkspaceRootPath,
                    workspaceAccessContext.projectAccessGrant());
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace folder not found");
        }
    }

    @Override
    public String requireReadablePath(WorkspaceAccessContext workspaceAccessContext, String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            return "";
        }
        return checkRequestedPath(workspaceAccessContext, relativePath);
    }

    @Override
    public void requireReadableResolvedPath(WorkspaceAccessContext workspaceAccessContext, String resolvedRelativePath) {
        if (resolvedRelativePath.isEmpty()) {
            return;
        }
        for (String name : resolvedRelativePath.split("/")) {
            if (isHiddenEntryName(name)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Path not found");
            }
        }
        requireVisibleToMember(workspaceAccessContext, resolvedRelativePath);
    }

    @Override
    public String requireSavablePath(WorkspaceAccessContext workspaceAccessContext, String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File path is required");
        }
        String normalizedRelativePath = checkRequestedPath(workspaceAccessContext, relativePath);
        if (normalizedRelativePath.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Path is not a file");
        }
        requireWritable(workspaceAccessContext, normalizedRelativePath);
        return normalizedRelativePath;
    }

    @Override
    public NewWorkspacePath requireCreatablePath(WorkspaceAccessContext workspaceAccessContext, String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Path is required");
        }
        String normalizedRelativePath = checkRequestedPath(workspaceAccessContext, relativePath);
        if (normalizedRelativePath.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, PATH_EXISTS_MESSAGE);
        }
        requireWritable(workspaceAccessContext, normalizedRelativePath);
        // The folders leading to a member's shared folder are not theirs to create: those must already exist.
        String[] names = normalizedRelativePath.split("/");
        int existingParents = 0;
        while (existingParents < names.length - 1 && !workspaceAccessContext.projectAccessGrant()
                .allowsPath(String.join("/", java.util.Arrays.copyOfRange(names, 0, existingParents + 1)))) {
            existingParents++;
        }
        return new NewWorkspacePath(normalizedRelativePath, existingParents);
    }

    @Override
    public String requireMovablePath(WorkspaceAccessContext workspaceAccessContext, String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Path is required");
        }
        String normalizedRelativePath = checkRequestedPath(workspaceAccessContext, relativePath);
        if (normalizedRelativePath.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, WORKSPACE_FOLDER_MESSAGE);
        }
        requireWritable(workspaceAccessContext, normalizedRelativePath);
        ProjectAccessGrant projectAccessGrant = workspaceAccessContext.projectAccessGrant();
        if (normalizedRelativePath.equals(projectAccessGrant.sharedFolderPath())) {
            auditService.recordAuditEvent(AuditEventType.ACCESS_DENIED, projectAccessGrant.userAccountId(),
                    projectAccessGrant.sharedProjectId(), "shared folder root: " + AuditedPaths.of(normalizedRelativePath));
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, SHARED_FOLDER_ROOT_MESSAGE);
        }
        return normalizedRelativePath;
    }

    @Override
    public void denyMissingParent(WorkspaceAccessContext workspaceAccessContext, NewWorkspacePath newWorkspacePath) {
        requireWritable(workspaceAccessContext, newWorkspacePath.relativePath().split("/")[0]);
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Path not found");
    }

    /**
     * The checks EVERY requested path passes (read, save, create), before the disk is touched: relative, no escape,
     * no hidden name, visible to the user, then the syntax rules (no control characters or "."/".." segments,
     * segments ≤ 255 bytes, path ≤ 1024 bytes). The order keeps the answers the explorer and save always gave.
     *
     * @return the normalized absolute path inside the workspace
     */
    private String checkRequestedPath(WorkspaceAccessContext workspaceAccessContext, String relativePath) {
        Path workspaceRootPath = workspaceAccessContext.workspaceDirectoryPath();
        Path requestedPath;
        try {
            requestedPath = Paths.get(relativePath);
        } catch (InvalidPathException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid path");
        }
        if (requestedPath.isAbsolute()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Path must be relative");
        }

        // Check 1: "../" escape
        Path normalizedPath = workspaceRootPath.resolve(requestedPath).normalize();
        if (!normalizedPath.startsWith(workspaceRootPath)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Path is outside the workspace");
        }

        // Hidden names (e.g. .git) are treated as not existing: checked on the raw path too, so ".git/../x" is refused
        for (Path pathPart : requestedPath) {
            if (isHiddenEntryName(pathPart.toString())) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Path not found");
            }
        }
        for (Path pathPart : workspaceRootPath.relativize(normalizedPath)) {
            if (isHiddenEntryName(pathPart.toString())) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Path not found");
            }
        }

        // Check 2: shared-folder scope (before touching the disk)
        requireVisibleToMember(workspaceAccessContext, toRelativePath(workspaceRootPath, normalizedPath));

        // Syntax (Feature C2): what a name may look like at all.
        requireValidPathSyntax(relativePath);
        return toRelativePath(workspaceRootPath, normalizedPath);
    }

    private static void requireValidPathSyntax(String relativePath) {
        if (relativePath.getBytes(StandardCharsets.UTF_8).length > MAX_PATH_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Path is too long");
        }
        for (int index = 0; index < relativePath.length(); index++) {
            char character = relativePath.charAt(index);
            if (character < 0x20 || character == 0x7F) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid path");
            }
        }
        for (String segment : relativePath.split("/")) {
            if (segment.equals(".") || segment.equals("..")) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid path");
            }
            if (segment.getBytes(StandardCharsets.UTF_8).length > MAX_SEGMENT_BYTES) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A name in the path is too long");
            }
        }
    }

    /** A save's or create's write rules: the role may change code, build files, then the member's shared folder. */
    private void requireWritable(WorkspaceAccessContext workspaceAccessContext, String normalizedRelativePath) {
        ProjectAccessGrant projectAccessGrant = workspaceAccessContext.projectAccessGrant();
        projectAccessGrant.requireCodeWrite(); // Feature O3: read-only roles (VIEWER) never write
        if (projectAccessGrant.isReadOnlyPath(normalizedRelativePath)) {
            auditService.recordAuditEvent(AuditEventType.ACCESS_DENIED, projectAccessGrant.userAccountId(),
                    projectAccessGrant.sharedProjectId(), "read-only build file: " + AuditedPaths.of(normalizedRelativePath));
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, BUILD_FILES_READ_ONLY_MESSAGE);
        }
        if (!projectAccessGrant.allowsPath(normalizedRelativePath)) {
            auditService.recordAuditEvent(AuditEventType.ACCESS_DENIED, projectAccessGrant.userAccountId(),
                    projectAccessGrant.sharedProjectId(), "path outside share: " + AuditedPaths.of(normalizedRelativePath));
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, NOT_SHARED_MESSAGE);
        }
    }

    @Override
    public boolean isVisibleToMember(WorkspaceAccessContext workspaceAccessContext, String normalizedRelativePath) {
        ProjectAccessGrant projectAccessGrant = workspaceAccessContext.projectAccessGrant();
        if (projectAccessGrant.allowsReadPath(normalizedRelativePath)) {
            return true; // whole project, root, inside the shared folder, or a read-only build file
        }
        // Parent folders leading to the share (e.g. "src" when the share is "src/payments")
        return projectAccessGrant.sharedFolderPath().startsWith(normalizedRelativePath + "/");
    }

    private static String toRelativePath(Path workspaceRootPath, Path absolutePath) {
        return workspaceRootPath.relativize(absolutePath).toString().replace('\\', '/');
    }

    @Override
    public boolean isHiddenEntryName(String entryName) {
        return entryName != null && HIDDEN_ENTRY_NAMES.contains(entryName.toLowerCase(Locale.ROOT));
    }

    private void requireVisibleToMember(WorkspaceAccessContext workspaceAccessContext, String normalizedRelativePath) {
        if (!isVisibleToMember(workspaceAccessContext, normalizedRelativePath)) {
            auditService.recordAuditEvent(AuditEventType.ACCESS_DENIED,
                    workspaceAccessContext.projectAccessGrant().userAccountId(),
                    workspaceAccessContext.projectAccessGrant().sharedProjectId(),
                    "path outside share: " + AuditedPaths.of(normalizedRelativePath));
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, NOT_SHARED_MESSAGE);
        }
    }
}