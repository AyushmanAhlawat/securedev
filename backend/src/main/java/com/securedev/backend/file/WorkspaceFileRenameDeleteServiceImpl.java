package com.securedev.backend.file;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.audit.AuditedPaths;
import com.securedev.backend.file.dto.FileDeletedResponse;
import com.securedev.backend.file.dto.FileNode;
import com.securedev.backend.workspace.WorkspaceGitLocks;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WorkspaceFileRenameDeleteServiceImpl implements WorkspaceFileRenameDeleteService {

    /** A recursive delete removes at most this many entries (more: nothing is removed, use the terminal). */
    static final int MAX_DELETED_ENTRIES = 100_000;
    static final String INTO_ITSELF_MESSAGE = "A folder can't be moved into itself";

    private final WorkspacePathResolver workspacePathResolver;
    private final AuditService auditService;
    /** Like saves and creates: never in the middle of a git update; one write at a time per workspace. */
    private final WorkspaceGitLocks workspaceGitLocks;
    private final WorkspaceFileWriteLimiter workspaceFileWriteLimiter;
    private final WorkspaceFileHelper workspaceFileHelper;

    public WorkspaceFileRenameDeleteServiceImpl(WorkspacePathResolver workspacePathResolver, AuditService auditService,
                                                WorkspaceGitLocks workspaceGitLocks,
                                                WorkspaceFileWriteLimiter workspaceFileWriteLimiter,
                                                WorkspaceFileHelper workspaceFileHelper) {
        this.workspacePathResolver = workspacePathResolver;
        this.auditService = auditService;
        this.workspaceGitLocks = workspaceGitLocks;
        this.workspaceFileWriteLimiter = workspaceFileWriteLimiter;
        this.workspaceFileHelper = workspaceFileHelper;
    }

    @Override
    public FileNode renamePath(String workspaceId, String fromRelativePath, String toRelativePath) {
        WorkspaceAccessContext workspaceAccessContext = workspacePathResolver.resolveWorkspaceAccess(workspaceId);
        workspaceFileWriteLimiter.recordFileWrite(workspaceAccessContext.projectAccessGrant().userAccountId());
        return workspaceGitLocks.withWorkspaceGitLock(workspaceAccessContext.workspaceId(), () -> {
            String from = workspacePathResolver.requireMovablePath(workspaceAccessContext, fromRelativePath);
            String to = workspacePathResolver.requireCreatablePath(workspaceAccessContext, toRelativePath).relativePath();
            if (to.startsWith(from + "/")) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, INTO_ITSELF_MESSAGE);
            }
            boolean folder;
            try {
                folder = workspaceFileHelper.renamePath(workspaceAccessContext, from, to);
            } catch (WorkspaceFileHelperException helperAnswer) {
                throw helperAnswer.toResponse("Could not rename");
            }
            auditService.recordAuditEvent(AuditEventType.WORKSPACE_FILE_RENAMED,
                    workspaceAccessContext.projectAccessGrant().userAccountId(),
                    workspaceAccessContext.projectAccessGrant().sharedProjectId(),
                    AuditedPaths.of(from) + " -> " + AuditedPaths.of(to));
            return new FileNode(to.substring(to.lastIndexOf('/') + 1), folder ? FileType.DIRECTORY : FileType.FILE, to);
        });
    }

    @Override
    public FileDeletedResponse deletePath(String workspaceId, String relativePath, boolean recursive) {
        WorkspaceAccessContext workspaceAccessContext = workspacePathResolver.resolveWorkspaceAccess(workspaceId);
        workspaceFileWriteLimiter.recordFileWrite(workspaceAccessContext.projectAccessGrant().userAccountId());
        return workspaceGitLocks.withWorkspaceGitLock(workspaceAccessContext.workspaceId(), () -> {
            String path = workspacePathResolver.requireMovablePath(workspaceAccessContext, relativePath);
            WorkspaceFileHelper.PathDeleted deleted;
            try {
                deleted = workspaceFileHelper.deletePath(workspaceAccessContext, path, recursive, MAX_DELETED_ENTRIES);
            } catch (WorkspaceFileHelperException helperAnswer) {
                throw helperAnswer.toResponse("Could not delete");
            }
            String kind = !deleted.folder() ? "file" : recursive ? "recursive" : "folder";
            auditService.recordAuditEvent(AuditEventType.WORKSPACE_FILE_DELETED,
                    workspaceAccessContext.projectAccessGrant().userAccountId(),
                    workspaceAccessContext.projectAccessGrant().sharedProjectId(),
                    AuditedPaths.of(path) + ", " + kind + ", " + deleted.removedEntries() + " entries");
            return new FileDeletedResponse(path, deleted.folder() ? FileType.DIRECTORY : FileType.FILE,
                    deleted.removedEntries());
        });
    }
}
