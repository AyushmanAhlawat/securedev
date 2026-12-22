package com.securedev.backend.file;

import com.securedev.backend.audit.AuditService;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectMemberRole;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceGitLocksImpl;
import com.securedev.backend.workspace.WorkspaceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Feature C2: what a create answers for the helper's outcomes (C2-B4: a folder gone meanwhile is a 409). */
class WorkspaceFileCreationServiceImplTest {

    @TempDir
    Path workTree;

    private WorkspaceFileHelper workspaceFileHelper;
    private WorkspaceFileCreationServiceImpl creationService;

    @BeforeEach
    void serviceWithHelper() {
        WorkspaceService workspaceService = mock(WorkspaceService.class);
        when(workspaceService.requireWorkspaceAccess(any(), anyString())).thenReturn(new WorkspaceAccessContext(
                "ws-create1", workTree, new ProjectAccessGrant(1L, 1L, ProjectMemberRole.MEMBER, "src/payments")));
        AuditService auditService = mock(AuditService.class);
        WorkspacePathResolverImpl resolver = new WorkspacePathResolverImpl(workspaceService,
                mock(CurrentUserProvider.class), auditService);
        workspaceFileHelper = mock(WorkspaceFileHelper.class);
        creationService = new WorkspaceFileCreationServiceImpl(resolver, auditService, new WorkspaceGitLocksImpl(),
                mock(WorkspaceFileWriteLimiter.class), workspaceFileHelper);
    }

    @Test
    void aFolderRemovedMeanwhileIsAConflictNotAServerError() {
        when(workspaceFileHelper.createFile(any(), anyString(), anyInt(), any()))
                .thenThrow(new WorkspaceFileHelperException(WorkspaceFileHelperException.Outcome.NOT_FOUND));
        when(workspaceFileHelper.createFolder(any(), anyString(), anyInt()))
                .thenThrow(new WorkspaceFileHelperException(WorkspaceFileHelperException.Outcome.NOT_FOUND));

        for (Runnable create : new Runnable[]{
                () -> creationService.createFile("ws-create1", "src/payments/a/b.txt", "x"),
                () -> creationService.createFolder("ws-create1", "src/payments/a")}) {
            ResponseStatusException conflict = assertThrows(ResponseStatusException.class, create::run);
            assertEquals(409, conflict.getStatusCode().value());
            assertEquals(WorkspaceFileCreationServiceImpl.FOLDER_CHANGED_MESSAGE, conflict.getReason());
        }
    }

    /** The folders leading to a member's share are theirs to use, never to create: one must exist (else 403). */
    @Test
    void foldersLeadingToTheShareMustExist() {
        when(workspaceFileHelper.createFile(any(), anyString(), anyInt(), any()))
                .thenThrow(new WorkspaceFileHelperException(WorkspaceFileHelperException.Outcome.REQUIRED_PARENT_MISSING));

        ResponseStatusException denied = assertThrows(ResponseStatusException.class,
                () -> creationService.createFile("ws-create1", "src/payments/x.txt", "x"));

        assertEquals(403, denied.getStatusCode().value());
        verify(workspaceFileHelper).createFile(any(), eq("src/payments/x.txt"), eq(1), any());
    }
}
