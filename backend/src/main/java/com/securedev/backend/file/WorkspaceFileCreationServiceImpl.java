package com.securedev.backend.file;

import com.securedev.backend.disk.WorkspaceDiskLimits;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.audit.AuditedPaths;
import com.securedev.backend.file.dto.FileContentResponse;
import com.securedev.backend.file.dto.FileNode;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceGitLocks;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class WorkspaceFileCreationServiceImpl implements WorkspaceFileCreationService {

    static final String FOLDER_CHANGED_MESSAGE = "The folder changed meanwhile; try again";

    private final WorkspacePathResolver workspacePathResolver;
    private final AuditService auditService;
    /** Creates take the workspace's git lock, like saves: never in the middle of an update; one create at a time. */
    private final WorkspaceGitLocks workspaceGitLocks;
    private final WorkspaceFileWriteLimiter workspaceFileWriteLimiter;
    /** Feature C2: the file or folder is made inside the workspace container, never on the host. */
    private final WorkspaceFileHelper workspaceFileHelper;
    /** J5.1: nothing new in a workspace over its disk limit. */
    private final WorkspaceDiskLimits workspaceDiskLimits;

    public WorkspaceFileCreationServiceImpl(WorkspacePathResolver workspacePathResolver, AuditService auditService,
                                            WorkspaceGitLocks workspaceGitLocks,
                                            WorkspaceFileWriteLimiter workspaceFileWriteLimiter,
                                            WorkspaceFileHelper workspaceFileHelper) {
        this(workspacePathResolver, auditService, workspaceGitLocks, workspaceFileWriteLimiter, workspaceFileHelper,
                WorkspaceDiskLimits.none());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public WorkspaceFileCreationServiceImpl(WorkspacePathResolver workspacePathResolver, AuditService auditService,
                                            WorkspaceGitLocks workspaceGitLocks,
                                            WorkspaceFileWriteLimiter workspaceFileWriteLimiter,
                                            WorkspaceFileHelper workspaceFileHelper, WorkspaceDiskLimits workspaceDiskLimits) {
        this.workspaceDiskLimits = workspaceDiskLimits;
        this.workspacePathResolver = workspacePathResolver;
        this.auditService = auditService;
        this.workspaceGitLocks = workspaceGitLocks;
        this.workspaceFileWriteLimiter = workspaceFileWriteLimiter;
        this.workspaceFileHelper = workspaceFileHelper;
    }

    @Override
    public FileContentResponse createFile(String workspaceId, String relativePath, String content) {
        String text = content == null ? "" : content;
        byte[] contentBytes = FileContentRules.requireSavableText(text);
        WorkspaceAccessContext workspaceAccessContext = workspacePathResolver.resolveWorkspaceAccess(workspaceId);
        workspaceFileWriteLimiter.recordFileWrite(workspaceAccessContext.projectAccessGrant().userAccountId());
        workspaceDiskLimits.requireRoomToWrite(workspaceAccessContext.workspaceId());
        return workspaceGitLocks.withWorkspaceGitLock(workspaceAccessContext.workspaceId(), () -> {
            WorkspacePathResolver.NewWorkspacePath newPath =
                    workspacePathResolver.requireCreatablePath(workspaceAccessContext, relativePath);
            WorkspaceFileHelper.FileWritten fileWritten;
            try {
                fileWritten = workspaceFileHelper.createFile(workspaceAccessContext, newPath.relativePath(),
                        newPath.existingParents(), contentBytes);
            } catch (WorkspaceFileHelperException helperAnswer) {
                throw answerFor(helperAnswer, workspaceAccessContext, newPath, "Could not create the file");
            }
            fileWritten.createdFolders().forEach(createdFolder ->
                    recordCreated(AuditEventType.WORKSPACE_FOLDER_CREATED, workspaceAccessContext, createdFolder));
            recordCreated(AuditEventType.WORKSPACE_FILE_CREATED, workspaceAccessContext, newPath.relativePath());
            return new FileContentResponse(newPath.relativePath(), text, contentBytes.length,
                    fileWritten.lastModified(), fileWritten.version());
        });
    }

    @Override
    public FileNode createFolder(String workspaceId, String relativePath) {
        WorkspaceAccessContext workspaceAccessContext = workspacePathResolver.resolveWorkspaceAccess(workspaceId);
        workspaceFileWriteLimiter.recordFileWrite(workspaceAccessContext.projectAccessGrant().userAccountId());
        workspaceDiskLimits.requireRoomToWrite(workspaceAccessContext.workspaceId());
        return workspaceGitLocks.withWorkspaceGitLock(workspaceAccessContext.workspaceId(), () -> {
            WorkspacePathResolver.NewWorkspacePath newPath =
                    workspacePathResolver.requireCreatablePath(workspaceAccessContext, relativePath);
            List<String> createdFolders;
            try {
                createdFolders = workspaceFileHelper.createFolder(workspaceAccessContext, newPath.relativePath(),
                        newPath.existingParents());
            } catch (WorkspaceFileHelperException helperAnswer) {
                throw answerFor(helperAnswer, workspaceAccessContext, newPath, "Could not create the folder");
            }
            createdFolders.forEach(createdFolder ->
                    recordCreated(AuditEventType.WORKSPACE_FOLDER_CREATED, workspaceAccessContext, createdFolder));
            String name = newPath.relativePath().substring(newPath.relativePath().lastIndexOf('/') + 1);
            return new FileNode(name, FileType.DIRECTORY, newPath.relativePath());
        });
    }

    /**
     * A folder that vanished meanwhile (the terminal removed it) is a conflict, not a server error (C2-B4); a folder
     * the user may not create is a 403 like a save's.
     */
    private RuntimeException answerFor(WorkspaceFileHelperException helperAnswer,
                                       WorkspaceAccessContext workspaceAccessContext,
                                       WorkspacePathResolver.NewWorkspacePath newPath, String failureMessage) {
        return switch (helperAnswer.outcome()) {
            case NOT_FOUND -> new ResponseStatusException(HttpStatus.CONFLICT, FOLDER_CHANGED_MESSAGE);
            case REQUIRED_PARENT_MISSING -> {
                workspacePathResolver.denyMissingParent(workspaceAccessContext, newPath);
                yield helperAnswer.toResponse(failureMessage);
            }
            default -> helperAnswer.toResponse(failureMessage);
        };
    }

    /** Only the PATH (capped, no control characters), never the content (like FILE_SAVED). */
    private void recordCreated(AuditEventType auditEventType, WorkspaceAccessContext workspaceAccessContext,
                               String relativePath) {
        auditService.recordAuditEvent(auditEventType, workspaceAccessContext.projectAccessGrant().userAccountId(),
                workspaceAccessContext.projectAccessGrant().sharedProjectId(), AuditedPaths.of(relativePath));
    }
}
