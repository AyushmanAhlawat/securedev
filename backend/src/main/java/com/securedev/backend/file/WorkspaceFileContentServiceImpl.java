package com.securedev.backend.file;

import com.securedev.backend.disk.WorkspaceDiskLimits;
import com.securedev.backend.antileak.WorkspaceFileReadLimiter;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.audit.AuditedPaths;
import com.securedev.backend.file.dto.FileContentResponse;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceGitLocks;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

@Service
public class WorkspaceFileContentServiceImpl implements WorkspaceFileContentService {

    private final WorkspacePathResolver workspacePathResolver;
    private final AuditService auditService;
    private final WorkspaceFileReadLimiter workspaceFileReadLimiter;
    /** Saves take the workspace's git lock: never a write in the middle of an update, and If-Match is atomic. */
    private final WorkspaceGitLocks workspaceGitLocks;
    private final WorkspaceFileWriteLimiter workspaceFileWriteLimiter;
    /** J5.1: no saves in a workspace over its disk limit. */
    private final WorkspaceDiskLimits workspaceDiskLimits;
    /** Feature C2: reads and saves run inside the workspace container, never on the host. */
    private final WorkspaceFileHelper workspaceFileHelper;

    static final String FILE_CHANGED_MESSAGE = "File changed since you opened it";

    public WorkspaceFileContentServiceImpl(WorkspacePathResolver workspacePathResolver,
                                           AuditService auditService,
                                           WorkspaceFileReadLimiter workspaceFileReadLimiter,
                                           WorkspaceGitLocks workspaceGitLocks,
                                           WorkspaceFileWriteLimiter workspaceFileWriteLimiter,
                                           WorkspaceFileHelper workspaceFileHelper) {
        this(workspacePathResolver, auditService, workspaceFileReadLimiter, workspaceGitLocks, workspaceFileWriteLimiter,
                workspaceFileHelper, WorkspaceDiskLimits.none());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public WorkspaceFileContentServiceImpl(WorkspacePathResolver workspacePathResolver,
                                           AuditService auditService,
                                           WorkspaceFileReadLimiter workspaceFileReadLimiter,
                                           WorkspaceGitLocks workspaceGitLocks,
                                           WorkspaceFileWriteLimiter workspaceFileWriteLimiter,
                                           WorkspaceFileHelper workspaceFileHelper, WorkspaceDiskLimits workspaceDiskLimits) {
        this.workspaceDiskLimits = workspaceDiskLimits;
        this.workspacePathResolver = workspacePathResolver;
        this.auditService = auditService;
        this.workspaceFileReadLimiter = workspaceFileReadLimiter;
        this.workspaceGitLocks = workspaceGitLocks;
        this.workspaceFileWriteLimiter = workspaceFileWriteLimiter;
        this.workspaceFileHelper = workspaceFileHelper;
    }

    @Override
    public FileContentResponse readFileContent(String workspaceId, String relativePath) {
        WorkspaceAccessContext workspaceAccessContext = workspacePathResolver.resolveWorkspaceAccess(workspaceId);
        String requestedPath = workspacePathResolver.requireReadablePath(workspaceAccessContext,
                requireFilePath(relativePath));
        // 429 before any byte is read if the user reads too fast.
        workspaceFileReadLimiter.recordFileRead(workspaceAccessContext.projectAccessGrant().userAccountId(),
                workspaceAccessContext.projectAccessGrant().sharedProjectId(), requestedPath);
        WorkspaceFileHelper.FileRead fileRead;
        try {
            fileRead = workspaceFileHelper.readFile(workspaceAccessContext, requestedPath);
        } catch (WorkspaceFileHelperException helperAnswer) {
            if (helperAnswer.outcome() == WorkspaceFileHelperException.Outcome.TOO_LARGE) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, FileContentRules.TOO_LARGE_TO_OPEN_MESSAGE);
            }
            throw helperAnswer.toResponse("Could not read file");
        }
        // Through a link inside the workspace: nothing is returned unless where it really is may be read too.
        workspacePathResolver.requireReadableResolvedPath(workspaceAccessContext, fileRead.resolvedPath());
        String fileText = decodeUtf8TextOrReject(fileRead.content());
        recordFileAuditEvent(AuditEventType.FILE_OPENED, workspaceAccessContext, fileRead.resolvedPath());
        return new FileContentResponse(fileRead.resolvedPath(), fileText, fileRead.content().length,
                fileRead.lastModified(), FileContentVersions.versionOf(fileRead.content()));
    }

    @Override
    public FileContentResponse saveFileContent(String workspaceId, String relativePath, String newContent,
                                               String expectedVersion) {
        if (newContent == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Content is required");
        }
        byte[] contentBytes = FileContentRules.requireSavableText(newContent);
        WorkspaceAccessContext workspaceAccessContext = workspacePathResolver.resolveWorkspaceAccess(workspaceId);
        workspaceFileWriteLimiter.recordFileWrite(workspaceAccessContext.projectAccessGrant().userAccountId());
        workspaceDiskLimits.requireRoomToWrite(workspaceAccessContext.workspaceId());
        // 403 for a folder member's read-only build file (readable, never saved).
        String savedPath = workspacePathResolver.requireSavablePath(workspaceAccessContext, relativePath);
        return workspaceGitLocks.withWorkspaceGitLock(workspaceAccessContext.workspaceId(), () -> {
            WorkspaceFileHelper.FileWritten fileWritten;
            try {
                // If-Match check and atomic replace in ONE helper run, inside the container.
                fileWritten = workspaceFileHelper.saveFile(workspaceAccessContext, savedPath, contentBytes,
                        expectedVersion);
            } catch (WorkspaceFileHelperException helperAnswer) {
                throw helperAnswer.toResponse("Could not save file");
            }
            recordFileAuditEvent(AuditEventType.FILE_SAVED, workspaceAccessContext, savedPath);
            return new FileContentResponse(savedPath, newContent, contentBytes.length, fileWritten.lastModified(),
                    fileWritten.version());
        });
    }

    private static String requireFilePath(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File path is required");
        }
        return relativePath;
    }

    /** Strict UTF-8 decode; NUL bytes or invalid UTF-8 mean "binary file". */
    private String decodeUtf8TextOrReject(byte[] fileBytes) {
        for (byte fileByte : fileBytes) {
            if (fileByte == 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Binary files cannot be opened");
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(fileBytes))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Binary files cannot be opened");
        }
    }

    /** Records a file action. Only the PATH is logged (capped, no control characters), never the content. */
    private void recordFileAuditEvent(AuditEventType auditEventType, WorkspaceAccessContext workspaceAccessContext,
                                      String relativePath) {
        auditService.recordAuditEvent(auditEventType,
                workspaceAccessContext.projectAccessGrant().userAccountId(),
                workspaceAccessContext.projectAccessGrant().sharedProjectId(),
                AuditedPaths.of(relativePath));
    }
}
