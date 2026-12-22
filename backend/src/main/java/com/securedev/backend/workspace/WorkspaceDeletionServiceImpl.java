package com.securedev.backend.workspace;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

@Service
public class WorkspaceDeletionServiceImpl implements WorkspaceDeletionService {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceDeletionServiceImpl.class);

    private final WorkspaceRepository workspaceRepository;
    private final WorkspaceStorageLocator workspaceStorageLocator;
    private final AuditService auditService;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final CompanyContext companyContext;

    public WorkspaceDeletionServiceImpl(WorkspaceRepository workspaceRepository,
                                        WorkspaceStorageLocator workspaceStorageLocator,
                                        AuditService auditService,
                                        ApplicationEventPublisher applicationEventPublisher,
                                        CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.workspaceRepository = workspaceRepository;
        this.workspaceStorageLocator = workspaceStorageLocator;
        this.auditService = auditService;
        this.applicationEventPublisher = applicationEventPublisher;
    }

    @Override
    @Transactional
    public void deleteWorkspace(String workspaceId, Long actingUserAccountId) {
        Workspace workspace = workspaceRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId).orElse(null);
        if (workspace == null) {
            return;
        }
        String refusalReason = findRefusalReason(workspace);
        if (refusalReason != null) {
            throw new IllegalStateException(refusalReason);
        }
        deleteCheckedWorkspace(workspace, actingUserAccountId);
    }

    @Override
    @Transactional
    public int deleteWorkspacesOfMember(Long sharedProjectId, Long memberUserAccountId, Long actingUserAccountId) {
        Workspace workspace = workspaceRepository.findWorkspaceOfUserInProject(companyContext.requireCompanyId(), sharedProjectId, memberUserAccountId)
                .orElse(null);
        if (workspace == null) {
            return 0;
        }
        String refusalReason = findRefusalReason(workspace);
        if (refusalReason != null) {
            // Not thrown: an exception here would roll back the caller's member removal too.
            LOGGER.error("Workspace {} was not deleted: {}", workspace.getWorkspaceId(), refusalReason);
            return 0;
        }
        deleteCheckedWorkspace(workspace, actingUserAccountId);
        return 1;
    }

    /** Both checks BEFORE anything is deleted: a bad path refuses the whole deletion. Null = safe to delete. */
    private String findRefusalReason(Workspace workspace) {
        if (!workspaceStorageLocator.isInsideWorkspaceRoot(Paths.get(workspace.getWorkspaceDirectoryPath()))) {
            return "Refusing to delete a workspace folder outside the workspace root";
        }
        if (!workspaceStorageLocator.isInsideGitStoreRoot(workspaceStorageLocator.gitStorePathOf(workspace.getWorkspaceId()))) {
            return "Refusing to delete a git store outside the git store root";
        }
        return null;
    }

    private void deleteCheckedWorkspace(Workspace workspace, Long actingUserAccountId) {
        String workspaceId = workspace.getWorkspaceId();
        Path workTreePath = Paths.get(workspace.getWorkspaceDirectoryPath());
        Path gitStorePath = workspaceStorageLocator.gitStorePathOf(workspaceId);
        Long sharedProjectId = workspace.getSharedProject().getSharedProjectId();

        workspaceRepository.delete(workspace);
        runAfterCommit(() -> {
            // AuditService uses REQUIRES_NEW, so it can write after this transaction has committed.
            auditService.recordAuditEvent(AuditEventType.WORKSPACE_DELETED, actingUserAccountId, sharedProjectId,
                    workspaceId);
            // Terminals are closed and the container removed BEFORE its mounted folders disappear.
            applicationEventPublisher.publishEvent(new WorkspaceDeletedEvent(workspaceId, sharedProjectId));
            deleteWorkspaceFolders(workspaceId, workTreePath, gitStorePath);
        });
    }

    /** Audit + files only once the row is really gone (not on rollback); without a transaction, right away. */
    private static void runAfterCommit(Runnable afterDeletion) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            afterDeletion.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                afterDeletion.run();
            }
        });
    }

    /** deleteRecursively removes symlinks themselves and never follows them. */
    private static void deleteWorkspaceFolders(String workspaceId, Path workTreePath, Path gitStorePath) {
        for (Path folderPath : new Path[]{workTreePath, gitStorePath}) {
            try {
                FileSystemUtils.deleteRecursively(folderPath);
            } catch (IOException deletionFailure) {
                LOGGER.warn("Could not delete all files of workspace {} ({})", workspaceId,
                        deletionFailure.getClass().getSimpleName());
            }
        }
    }
}
