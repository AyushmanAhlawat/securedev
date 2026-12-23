package com.securedev.backend.workspace;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectAccessPolicy;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.workspace.dto.WorkspaceResponse;
import jakarta.persistence.EntityManager;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;

@Service
public class WorkspaceServiceImpl implements WorkspaceService {

    private static final String WORKSPACE_ID_PREFIX = "ws-";

    private final WorkspaceRepository workspaceRepository;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final WorkspaceStorageLocator workspaceStorageLocator;
    private final EntityManager entityManager;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final CompanyContext companyContext;

    public WorkspaceServiceImpl(WorkspaceRepository workspaceRepository,
                                ProjectAccessPolicy projectAccessPolicy,
                                WorkspaceStorageLocator workspaceStorageLocator,
                                EntityManager entityManager,
                                ApplicationEventPublisher applicationEventPublisher,
                                CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.workspaceRepository = workspaceRepository;
        this.projectAccessPolicy = projectAccessPolicy;
        this.workspaceStorageLocator = workspaceStorageLocator;
        this.entityManager = entityManager;
        this.applicationEventPublisher = applicationEventPublisher;
    }

    @Override
    @Transactional
    public WorkspaceResponse openWorkspace(Long actingUserAccountId, Long sharedProjectId) {
        projectAccessPolicy.requireProjectAccess(actingUserAccountId, sharedProjectId);

        // Reuse the existing workspace: never clone twice for the same user + project.
        var existingWorkspace =
                workspaceRepository.findWorkspaceOfUserInProject(companyContext.requireCompanyId(), sharedProjectId, actingUserAccountId);
        if (existingWorkspace.isPresent()) {
            Workspace workspace = existingWorkspace.get();
            if (workspace.getStatus() == WorkspaceStatus.FAILED) {
                // Retry: same id and folder, prepared again in the background.
                requireGithubAppInstallation(workspace.getSharedProject());
                workspace.setStatus(WorkspaceStatus.CREATING);
                requestWorkspacePreparation(workspace, actingUserAccountId);
            }
            return WorkspaceResponse.from(workspace);
        }

        // getReference = no extra SELECT; ids are already verified by the access check.
        SharedProject sharedProject = entityManager.getReference(SharedProject.class, sharedProjectId);
        UserAccount workspaceUserAccount = entityManager.getReference(UserAccount.class, actingUserAccountId);
        requireGithubAppInstallation(sharedProject);

        String workspaceId = WORKSPACE_ID_PREFIX + UUID.randomUUID().toString().substring(0, 8);
        Path workspaceDirectoryPath = workspaceStorageLocator.workTreePathOf(workspaceId);

        Workspace workspace = workspaceRepository.save(
                new Workspace(workspaceId, sharedProject, workspaceUserAccount, workspaceDirectoryPath.toString()));
        requestWorkspacePreparation(workspace, actingUserAccountId);
        return WorkspaceResponse.from(workspace); // CREATING: the client polls GET /workspaces/{id}
    }

    @Override
    @Transactional(readOnly = true)
    public WorkspaceResponse getWorkspace(Long actingUserAccountId, String workspaceId) {
        Workspace workspace = requireOwnWorkspace(actingUserAccountId, workspaceId);
        // Same check as every other workspace route: removed members and disabled projects are refused.
        projectAccessPolicy.requireProjectAccess(
                actingUserAccountId, workspace.getSharedProject().getSharedProjectId());
        return WorkspaceResponse.from(workspace);
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkspaceAccessState> listWorkspaceAccessOfUser(Long userAccountId) {
        return workspaceRepository.findAllOfUser(companyContext.requireCompanyId(), userAccountId).stream()
                .map(workspace -> {
                    Long sharedProjectId = workspace.getSharedProject().getSharedProjectId();
                    WorkspaceAccessState.Access access;
                    try {
                        access = projectAccessPolicy.requireProjectMembership(userAccountId, sharedProjectId)
                                .canWriteCode() ? WorkspaceAccessState.Access.WRITE : WorkspaceAccessState.Access.READ_ONLY;
                    } catch (ResponseStatusException noAccess) {
                        access = WorkspaceAccessState.Access.NONE;
                    }
                    return new WorkspaceAccessState(workspace.getWorkspaceId(), sharedProjectId, access);
                })
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasWorkspaceInProject(Long sharedProjectId, Long userAccountId) {
        return workspaceRepository.findWorkspaceOfUserInProject(companyContext.requireCompanyId(), sharedProjectId,
                userAccountId).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsWorkspace(String workspaceId) {
        return workspaceId != null && workspaceRepository.existsByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkspaceOwnership> findWorkspaceOwnership(String workspaceId) {
        if (workspaceId == null) {
            return Optional.empty();
        }
        return workspaceRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId).map(workspace -> new WorkspaceOwnership(
                workspace.getWorkspaceId(), workspace.getSharedProject().getSharedProjectId(),
                workspace.getWorkspaceUserAccount().getUserAccountId(),
                workspace.getWorkspaceUserAccount().getGithubLogin()));
    }

    @Override
    @Transactional(readOnly = true)
    public WorkspaceAccessContext requireWorkspaceAccess(Long actingUserAccountId, String workspaceId) {
        Workspace workspace = requireOwnWorkspace(actingUserAccountId, workspaceId);
        if (workspace.getStatus() != WorkspaceStatus.READY) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Workspace is not ready");
        }
        // Re-check membership EVERY time: if the owner removed this user, access stops immediately.
        ProjectAccessGrant projectAccessGrant = projectAccessPolicy.requireProjectAccess(
                actingUserAccountId, workspace.getSharedProject().getSharedProjectId());
        return new WorkspaceAccessContext(
                workspace.getWorkspaceId(),
                Paths.get(workspace.getWorkspaceDirectoryPath()),
                projectAccessGrant);
    }

    /** 404 if missing OR belongs to someone else (don't reveal other people's workspaces). */
    private Workspace requireOwnWorkspace(Long actingUserAccountId, String workspaceId) {
        return workspaceRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId)
                .filter(workspace -> workspace.getWorkspaceUserAccount().getUserAccountId().equals(actingUserAccountId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found"));
    }

    /** Projects connected before Feature D have no GitHub App installation saved (fast fail, no worker). */
    private static void requireGithubAppInstallation(SharedProject sharedProject) {
        if (sharedProject.getGithubAppInstallationId() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Ask the owner to reconnect this project with the SecureDev GitHub App");
        }
    }

    /** Handled after the commit by WorkspacePreparationEventListener (cloning never blocks this request). */
    private void requestWorkspacePreparation(Workspace workspace, Long actingUserAccountId) {
        applicationEventPublisher.publishEvent(new WorkspacePreparationRequestedEvent(
                workspace.getWorkspaceId(), workspace.getSharedProject().getSharedProjectId(), actingUserAccountId));
    }
}