package com.securedev.backend.terminal;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.packages.WorkspacePackageNetworkService;
import com.securedev.backend.projectservices.WorkspaceServicesRunner;
import com.securedev.backend.projectservices.WorkspaceSetupRunner;
import com.securedev.backend.runtime.WorkspaceCacheStore;
import com.securedev.backend.runtime.WorkspaceContainerImage;
import com.securedev.backend.runtime.WorkspaceContainerMount;
import com.securedev.backend.runtime.WorkspaceContainerRequest;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.runtime.WorkspaceContainerSpec;
import com.securedev.backend.runtime.WorkspaceContainerSpecFactory;
import com.securedev.backend.runtime.WorkspaceContainerSpecRefusedException;
import com.securedev.backend.runtime.WorkspaceContainerSummary;
import com.securedev.backend.runtime.WorkspaceShellOutputListener;
import com.securedev.backend.runtime.WorkspaceShellSession;
import com.securedev.backend.toolchain.ProjectToolchainService;
import com.securedev.backend.toolchain.WorkspaceToolchainLayout;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

@Service
public class WorkspaceContainerServiceImpl implements WorkspaceContainerService {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceContainerServiceImpl.class);
    static final String CONTAINER_START_FAILED_MESSAGE = "The workspace terminal could not be started";
    static final String REMOVED_OUTSIDE_SECUREDEV_REASON = "removed outside SecureDev";
    /** Feature I4: fixed reasons of {@link WorkspaceContainerEndedEvent} (shown in PREVIEW_CLOSED). */
    static final String CONTAINER_STOPPED_REASON = "workspace stopped";
    static final String CONTAINER_REPLACED_REASON = "workspace container replaced";
    static final String CONTAINER_REMOVED_REASON = "workspace container removed";

    private final WorkspaceService workspaceService;
    private final ProjectToolchainService projectToolchainService;
    private final WorkspaceContainerRepository workspaceContainerRepository;
    private final WorkspaceContainerSpecFactory workspaceContainerSpecFactory;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final AuditService auditService;
    /** Feature I2: the workspace's own network, shared only with the package gateway. */
    private final WorkspacePackageNetworkService workspacePackageNetworkService;
    private final WorkspaceCacheStore workspaceCacheStore;
    /** Feature I3: the owner-confirmed services (mongo, redis, …) and env values of the project. */
    private final WorkspaceServicesRunner workspaceServicesRunner;
    private final WorkspaceSetupRunner workspaceSetupRunner;
    private final ApplicationEventPublisher applicationEventPublisher;
    /** Feature C2 (G3): never a start or a new shell while the container is paused for git on the host. */
    private final WorkspaceWorkTreeGuard workspaceWorkTreeGuard;
    /**
     * Every write gets its OWN transaction: cleanup runs in other transactions' after-commit phase, where a
     * REQUIRED write would join the already committed transaction and silently never be saved (I3-B1).
     */
    private final TransactionTemplate ownTransactionTemplate;
    /** J1: per-user cap on running workspaces (null repository = no cap, e.g. in unit tests). */
    private final com.securedev.backend.workspace.WorkspaceRepository workspaceRepository;
    private final int maxRunningWorkspacesPerUser;
    private final CompanyContext companyContext;
    /** One lock per workspace: two tabs opening a terminal at once must not create two containers. */
    private final ConcurrentHashMap<String, ReentrantLock> workspaceLocks = new ConcurrentHashMap<>();

    public WorkspaceContainerServiceImpl(WorkspaceService workspaceService,
                                         ProjectToolchainService projectToolchainService,
                                         WorkspaceContainerRepository workspaceContainerRepository,
                                         WorkspaceContainerSpecFactory workspaceContainerSpecFactory,
                                         WorkspaceContainerRuntime workspaceContainerRuntime,
                                         AuditService auditService,
                                         WorkspacePackageNetworkService workspacePackageNetworkService,
                                         WorkspaceCacheStore workspaceCacheStore,
                                         WorkspaceServicesRunner workspaceServicesRunner,
                                         WorkspaceSetupRunner workspaceSetupRunner,
                                         PlatformTransactionManager platformTransactionManager,
                                         ApplicationEventPublisher applicationEventPublisher,
                                         WorkspaceWorkTreeGuard workspaceWorkTreeGuard,
                                         CompanyContext companyContext) {
        this(workspaceService, projectToolchainService, workspaceContainerRepository, workspaceContainerSpecFactory,
                workspaceContainerRuntime, auditService, workspacePackageNetworkService, workspaceCacheStore,
                workspaceServicesRunner, workspaceSetupRunner, platformTransactionManager, applicationEventPublisher,
                workspaceWorkTreeGuard, companyContext, null, UserLimitsProperties.none());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public WorkspaceContainerServiceImpl(WorkspaceService workspaceService,
                                         ProjectToolchainService projectToolchainService,
                                         WorkspaceContainerRepository workspaceContainerRepository,
                                         WorkspaceContainerSpecFactory workspaceContainerSpecFactory,
                                         WorkspaceContainerRuntime workspaceContainerRuntime,
                                         AuditService auditService,
                                         WorkspacePackageNetworkService workspacePackageNetworkService,
                                         WorkspaceCacheStore workspaceCacheStore,
                                         WorkspaceServicesRunner workspaceServicesRunner,
                                         WorkspaceSetupRunner workspaceSetupRunner,
                                         PlatformTransactionManager platformTransactionManager,
                                         ApplicationEventPublisher applicationEventPublisher,
                                         WorkspaceWorkTreeGuard workspaceWorkTreeGuard,
                                         CompanyContext companyContext,
                                         com.securedev.backend.workspace.WorkspaceRepository workspaceRepository,
                                         UserLimitsProperties userLimitsProperties) {
        this.workspaceRepository = workspaceRepository;
        this.maxRunningWorkspacesPerUser = workspaceRepository == null ? 0 : userLimitsProperties.maxRunningWorkspacesPerUser();
        this.companyContext = companyContext;
        this.workspaceService = workspaceService;
        this.projectToolchainService = projectToolchainService;
        this.workspaceContainerRepository = workspaceContainerRepository;
        this.workspaceContainerSpecFactory = workspaceContainerSpecFactory;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.auditService = auditService;
        this.workspacePackageNetworkService = workspacePackageNetworkService;
        this.workspaceCacheStore = workspaceCacheStore;
        this.workspaceServicesRunner = workspaceServicesRunner;
        this.workspaceSetupRunner = workspaceSetupRunner;
        this.applicationEventPublisher = applicationEventPublisher;
        this.workspaceWorkTreeGuard = workspaceWorkTreeGuard;
        this.ownTransactionTemplate = new TransactionTemplate(platformTransactionManager);
        this.ownTransactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    static final String TOO_MANY_RUNNING_MESSAGE =
            "You have too many workspaces running. Close one (or let it stop when idle) and try again.";

    /** J1: before a stopped workspace starts, the user's OTHER running workspaces are counted (soft cap). */
    private void requireRoomForAnotherRunningWorkspace(Long actingUserAccountId, String workspaceId) {
        if (maxRunningWorkspacesPerUser <= 0) {
            return;
        }
        Long companyId = companyContext.requireCompanyId();
        long running = workspaceRepository.findAllOfUser(companyId, actingUserAccountId).stream()
                .map(com.securedev.backend.workspace.Workspace::getWorkspaceId)
                .filter(otherWorkspaceId -> !otherWorkspaceId.equals(workspaceId))
                .filter(otherWorkspaceId -> workspaceContainerRepository.findByCompanyIdAndWorkspaceId(companyId, otherWorkspaceId)
                        .filter(container -> container.getState() == WorkspaceContainerState.RUNNING).isPresent())
                .count();
        if (running >= maxRunningWorkspacesPerUser) {
            throw new com.securedev.backend.config.TooManyRequestsException(TOO_MANY_RUNNING_MESSAGE, java.time.Duration.ofMinutes(1));
        }
    }

    private void saveInOwnTransaction(WorkspaceContainer workspaceContainer) {
        ownTransactionTemplate.executeWithoutResult(transactionStatus -> workspaceContainerRepository.save(workspaceContainer));
    }

    private void deleteInOwnTransaction(WorkspaceContainer workspaceContainer) {
        ownTransactionTemplate.executeWithoutResult(transactionStatus ->
                workspaceContainerRepository.delete(workspaceContainer));
    }

    @Override
    public RunningWorkspaceContainer ensureTerminalContainerRunning(Long actingUserAccountId, String workspaceId) {
        workspaceService.requireWorkspaceAccess(actingUserAccountId, workspaceId).projectAccessGrant().requireCodeWrite();
        return ensureWorkspaceContainerRunning(actingUserAccountId, workspaceId);
    }

    @Override
    public RunningWorkspaceContainer ensureWorkspaceContainerRunning(Long actingUserAccountId, String workspaceId) {
        WorkspaceAccessContext workspaceAccessContext =
                workspaceService.requireWorkspaceAccess(actingUserAccountId, workspaceId);
        // 409 "Toolchain not ready" before any Docker call.
        WorkspaceToolchainLayout workspaceToolchainLayout = projectToolchainService
                .requireReadyWorkspaceToolchain(workspaceAccessContext.projectAccessGrant().sharedProjectId());
        return withWorkspaceLock(workspaceAccessContext.workspaceId(),
                () -> ensureRunningWhileLocked(actingUserAccountId, workspaceAccessContext, workspaceToolchainLayout));
    }

    private <T> T withWorkspaceLock(String workspaceId, Supplier<T> lockedWork) {
        ReentrantLock workspaceLock = workspaceLocks.computeIfAbsent(workspaceId, lockedWorkspaceId -> new ReentrantLock());
        workspaceLock.lock();
        try {
            return lockedWork.get();
        } finally {
            workspaceLock.unlock();
        }
    }

    @Override
    public java.util.Optional<RunningWorkspaceContainer> findRunningWorkspaceContainer(String workspaceId) {
        return workspaceContainerRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId)
                .filter(workspaceContainer -> workspaceContainer.getState() == WorkspaceContainerState.RUNNING)
                .filter(workspaceContainer -> workspaceContainer.getContainerId() != null)
                .map(workspaceContainer -> new RunningWorkspaceContainer(workspaceId,
                        workspaceContainer.getContainerId(), workspaceContainer.getSharedProjectId()));
    }

    @Override
    public void recordWorkspaceContainerActivity(String workspaceId) {
        workspaceContainerRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId).ifPresent(workspaceContainer -> {
            workspaceContainer.recordActivity(Instant.now());
            saveInOwnTransaction(workspaceContainer);
        });
    }

    private RunningWorkspaceContainer ensureRunningWhileLocked(Long actingUserAccountId,
                                                               WorkspaceAccessContext workspaceAccessContext,
                                                               WorkspaceToolchainLayout workspaceToolchainLayout) {
        String workspaceId = workspaceAccessContext.workspaceId();
        Long sharedProjectId = workspaceAccessContext.projectAccessGrant().sharedProjectId();
        WorkspaceContainer workspaceContainer = workspaceContainerRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId)
                .orElseGet(() -> new WorkspaceContainer(companyContext.requireCompanyId(), workspaceId, sharedProjectId));
        boolean wasRunning = workspaceContainer.getState() == WorkspaceContainerState.RUNNING;
        if (!wasRunning) {
            requireRoomForAnotherRunningWorkspace(actingUserAccountId, workspaceId);
        }
        String previousContainerId = workspaceContainer.getContainerId();
        try {
            // Before the container: its network (with the gateway as "packages") must exist.
            String workspaceNetworkName = workspacePackageNetworkService.prepareWorkspaceNetwork(workspaceId).orElse(null);
            WorkspaceContainerSpec workspaceContainerSpec = workspaceContainerSpecFactory.createWorkspaceContainerSpec(
                    containerRequestOf(companyContext.requireCompanyId(), workspaceAccessContext, workspaceToolchainLayout, workspaceNetworkName,
                            workspaceServicesRunner.confirmedWorkspaceEnvironment(sharedProjectId)));
            // The image's CONTENT id too: a rebuilt securedev-base:1 (same name) recreates the container.
            String specFingerprint = fingerprintOf(workspaceContainerSpec,
                    workspaceContainerRuntime.imageIdOf(workspaceContainerSpec.imageName()).orElse("image-not-present"));
            String runningContainerId = reuseOrCreateContainer(workspaceContainer, workspaceContainerSpec, specFingerprint);
            workspaceContainer.markRunning(runningContainerId, specFingerprint, Instant.now());
            saveInOwnTransaction(workspaceContainer);
            if (!wasRunning || !runningContainerId.equals(previousContainerId)) {
                auditService.recordAuditEvent(AuditEventType.WORKSPACE_CONTAINER_STARTED, actingUserAccountId,
                        sharedProjectId, workspaceId + " (" + workspaceContainerSpec.imageName() + ")");
            }
            startWorkspaceServices(workspaceAccessContext, runningContainerId);
            // In the background, once per confirmed version (re-runs only after the owner confirms again).
            workspaceSetupRunner.startSetupIfNeeded(workspaceId, sharedProjectId, runningContainerId);
            return new RunningWorkspaceContainer(workspaceId, runningContainerId, sharedProjectId);
        } catch (WorkspaceContainerRuntimeException | WorkspaceContainerSpecRefusedException startFailure) {
            // Both carry fixed, path-free messages.
            LOGGER.warn("Workspace container for {} was not started: {}", workspaceId, startFailure.getMessage());
            removeContainerQuietly(workspaceContainer.getContainerId());
            workspaceContainer.markFailed();
            saveInOwnTransaction(workspaceContainer);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, CONTAINER_START_FAILED_MESSAGE);
        }
    }

    /**
     * Same spec and running → reuse; same spec and stopped → start; spec changed (e.g. new toolchain versions)
     * or container gone → remove leftovers with this workspace's label and create anew.
     */
    private String reuseOrCreateContainer(WorkspaceContainer workspaceContainer,
                                          WorkspaceContainerSpec workspaceContainerSpec, String specFingerprint) {
        String workspaceId = workspaceContainerSpec.workspaceId();
        Optional<WorkspaceContainerSummary> knownContainer =
                workspaceContainerRuntime.findContainer(workspaceContainer.getContainerId())
                        .filter(containerSummary -> workspaceId.equals(containerSummary.workspaceId()))
                        .filter(containerSummary -> specFingerprint.equals(workspaceContainer.getSpecFingerprint()));
        if (workspaceContainer.getContainerId() != null
                && workspaceContainerRuntime.findContainer(workspaceContainer.getContainerId()).isEmpty()) {
            auditContainerStopped(workspaceContainer, REMOVED_OUTSIDE_SECUREDEV_REASON);
        }
        if (knownContainer.isPresent()) {
            if (!knownContainer.get().running()) {
                startWithPackageSettings(workspaceId, knownContainer.get().containerId());
            }
            return knownContainer.get().containerId();
        }
        if (workspaceContainer.getContainerId() != null) {
            // The old container (and its address) goes: previews of it end first.
            applicationEventPublisher.publishEvent(new WorkspaceContainerEndedEvent(workspaceId, CONTAINER_REPLACED_REASON));
        }
        removeLeftoverContainers(workspaceId);
        String createdContainerId = workspaceContainerRuntime.createContainer(workspaceContainerSpec);
        // Remembered before starting, so a failed start removes this container instead of leaking it.
        workspaceContainer.markRunning(createdContainerId, specFingerprint, Instant.now());
        startWithPackageSettings(workspaceId, createdContainerId);
        return createdContainerId;
    }

    /**
     * The project's confirmed services, in this container's network namespace. A service that cannot start does not
     * take the terminal down with it (logged with fixed texts; retried on the next terminal open).
     */
    private void startWorkspaceServices(WorkspaceAccessContext workspaceAccessContext, String runningContainerId) {
        try {
            workspaceServicesRunner.ensureWorkspaceServicesRunning(workspaceAccessContext.workspaceId(),
                    workspaceAccessContext.projectAccessGrant().sharedProjectId(), runningContainerId,
                    workspaceAccessContext.workspaceDirectoryPath());
        } catch (WorkspaceContainerRuntimeException | WorkspaceContainerSpecRefusedException serviceFailure) {
            LOGGER.warn("Services of workspace {} not (all) started: {}", workspaceAccessContext.workspaceId(),
                    serviceFailure.getMessage());
        }
    }

    /**
     * The package settings are written only while nothing runs in the container (the member cannot swap the folder
     * for a link meanwhile), then it starts; never while git holds the work tree.
     */
    private void startWithPackageSettings(String workspaceId, String containerId) {
        workspaceWorkTreeGuard.withWorkTreeLock(workspaceId, () -> {
            workspaceCacheStore.writeCargoPackageSource(workspaceId);
            workspaceContainerRuntime.startContainer(containerId);
            return null;
        });
    }

    @Override
    public WorkspaceShellSession openWorkspaceShell(RunningWorkspaceContainer runningWorkspaceContainer, int columns,
                                                    int rows, WorkspaceShellOutputListener workspaceShellOutputListener) {
        try {
            return workspaceWorkTreeGuard.withWorkTreeLock(runningWorkspaceContainer.workspaceId(), () ->
                    workspaceContainerRuntime.openInteractiveShell(runningWorkspaceContainer.containerId(), columns,
                            rows, workspaceShellOutputListener));
        } catch (WorkspaceContainerRuntimeException shellFailure) {
            LOGGER.warn("Shell for {} was not opened: {}", runningWorkspaceContainer.workspaceId(), shellFailure.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, CONTAINER_START_FAILED_MESSAGE);
        }
    }

    @Override
    public List<CompanyWorkspaceId> findRunningWorkspaceIdsIdleSince(Instant idleCutoff) {
        return workspaceContainerRepository.findAllByState(WorkspaceContainerState.RUNNING).stream()
                .filter(workspaceContainer -> workspaceContainer.getLastActivityAt().isBefore(idleCutoff))
                .map(workspaceContainer -> new CompanyWorkspaceId(workspaceContainer.getCompanyId(),
                        workspaceContainer.getWorkspaceId()))
                .toList();
    }

    @Override
    public void stopWorkspaceContainer(String workspaceId, String safeReason) {
        withWorkspaceLock(workspaceId, () -> {
            workspaceContainerRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId)
                    .filter(workspaceContainer -> workspaceContainer.getState() == WorkspaceContainerState.RUNNING)
                    .ifPresent(workspaceContainer -> {
                        applicationEventPublisher.publishEvent(new WorkspaceContainerEndedEvent(workspaceId, CONTAINER_STOPPED_REASON));
                        // Services first: they live in this container's network namespace.
                        workspaceServicesRunner.stopWorkspaceServices(workspaceId);
                        workspaceContainerRuntime.stopContainer(workspaceContainer.getContainerId());
                        workspaceContainer.markStopped();
                        saveInOwnTransaction(workspaceContainer);
                        auditContainerStopped(workspaceContainer, safeReason);
                    });
            return null;
        });
    }

    @Override
    public void removeWorkspaceContainer(String workspaceId, String safeReason) {
        withWorkspaceLock(workspaceId, () -> {
            Optional<WorkspaceContainer> workspaceContainer = workspaceContainerRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId);
            boolean hadContainer = workspaceContainer.map(WorkspaceContainer::getContainerId).isPresent();
            // Always (even without a known container): the preview gateway must leave the network before it goes.
            applicationEventPublisher.publishEvent(new WorkspaceContainerEndedEvent(workspaceId, CONTAINER_REMOVED_REASON));
            workspaceServicesRunner.removeWorkspaceServices(workspaceId);
            workspaceContainer.map(WorkspaceContainer::getContainerId).ifPresent(workspaceContainerRuntime::removeContainer);
            removeLeftoverContainers(workspaceId);
            removeWorkspaceNetworkQuietly(workspaceId);
            workspaceContainer.ifPresent(this::deleteInOwnTransaction);
            if (hadContainer) {
                auditContainerStopped(workspaceContainer.get(), safeReason);
            }
            return null;
        });
    }

    @Override
    public int removeProjectWorkspaceContainers(Long sharedProjectId, String safeReason) {
        List<WorkspaceContainer> projectContainers = workspaceContainerRepository.findAllByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId);
        projectContainers.forEach(workspaceContainer ->
                removeWorkspaceContainer(workspaceContainer.getWorkspaceId(), safeReason));
        return projectContainers.size();
    }

    @Override
    public int forgetContainersRemovedOutsideSecureDev() {
        int forgottenCount = 0;
        for (WorkspaceContainer knownContainer : workspaceContainerRepository.findAllByContainerIdIsNotNull()) {
            if (companyContext.callAs(knownContainer.getCompanyId(), () -> withWorkspaceLock(
                    knownContainer.getWorkspaceId(), () -> forgetIfRemovedOutside(knownContainer.getWorkspaceId())))) {
                forgottenCount++;
            }
        }
        return forgottenCount;
    }

    /** Re-read under the lock: "ensure running" may have replaced the container meanwhile. */
    private boolean forgetIfRemovedOutside(String workspaceId) {
        Optional<WorkspaceContainer> workspaceContainer = workspaceContainerRepository.findByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId)
                .filter(currentContainer -> currentContainer.getContainerId() != null)
                .filter(currentContainer -> workspaceContainerRuntime.findContainer(currentContainer.getContainerId()).isEmpty());
        workspaceContainer.ifPresent(removedContainer -> {
            applicationEventPublisher.publishEvent(new WorkspaceContainerEndedEvent(workspaceId, CONTAINER_REMOVED_REASON));
            auditContainerStopped(removedContainer, REMOVED_OUTSIDE_SECUREDEV_REASON);
            removedContainer.markRemovedOutsideSecureDev();
            saveInOwnTransaction(removedContainer);
        });
        return workspaceContainer.isPresent();
    }

    @Override
    public int removeOrphanedWorkspaceContainers() {
        int removedCount = 0;
        for (WorkspaceContainerSummary managedContainer : workspaceContainerRuntime.findManagedContainers()) {
            String workspaceId = managedContainer.workspaceId();
            Long companyId = managedContainer.companyId();
            if (workspaceId == null) {
                continue; // installer containers have no workspace label
            }
            // Live workspaces keep theirs. A container without a company label is from before Feature O: removed,
            // and created again (labelled, with the per-company folders) on next use.
            if (companyId != null && companyContext.callAs(companyId, () -> workspaceService.existsWorkspace(workspaceId))) {
                continue;
            }
            workspaceContainerRuntime.removeContainer(managedContainer.containerId());
            if (companyId != null) {
                companyContext.runAs(companyId, () -> workspaceContainerRepository
                        .findByCompanyIdAndWorkspaceId(companyId, workspaceId).ifPresent(this::deleteInOwnTransaction));
            }
            removedCount++;
        }
        return removedCount;
    }

    @Override
    public int removeOrphanedWorkspaceNetworks() {
        return workspacePackageNetworkService.removeOrphanWorkspaceNetworks((companyId, workspaceId) ->
                companyContext.callAs(companyId, () -> workspaceService.existsWorkspace(workspaceId)));
    }

    private void auditContainerStopped(WorkspaceContainer workspaceContainer, String safeReason) {
        auditService.recordAuditEvent(AuditEventType.WORKSPACE_CONTAINER_STOPPED, null,
                workspaceContainer.getSharedProjectId(), workspaceContainer.getWorkspaceId() + ": " + safeReason);
    }

    private static WorkspaceContainerRequest containerRequestOf(Long companyId,
                                                                WorkspaceAccessContext workspaceAccessContext,
                                                                WorkspaceToolchainLayout workspaceToolchainLayout,
                                                                String workspaceNetworkName,
                                                                java.util.Map<String, String> projectEnvironment) {
        return new WorkspaceContainerRequest(
                companyId,
                workspaceAccessContext.workspaceId(),
                workspaceAccessContext.workspaceDirectoryPath(),
                workspaceToolchainLayout.tauriImage() ? WorkspaceContainerImage.TAURI : WorkspaceContainerImage.BASE,
                workspaceToolchainLayout.architectureStoreDirectory(),
                workspaceToolchainLayout.containerBinDirectories(),
                workspaceNetworkName,
                projectEnvironment);
    }

    /**
     * Image name AND content id + network + environment + mounts (container side and mode): what a running container
     * cannot change. Hashed: env values never leave this method.
     */
    static String fingerprintOf(WorkspaceContainerSpec workspaceContainerSpec, String imageId) {
        StringBuilder fingerprintSource = new StringBuilder(workspaceContainerSpec.imageName()).append('\n')
                .append("image ").append(imageId).append('\n')
                .append("network ").append(workspaceContainerSpec.networkMode()).append('\n');
        workspaceContainerSpec.environment().forEach(variable -> fingerprintSource.append(variable).append('\n'));
        for (WorkspaceContainerMount mount : workspaceContainerSpec.mounts()) {
            fingerprintSource.append(mount.hostPath()).append(" -> ").append(mount).append('\n');
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(fingerprintSource.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is not available", impossible);
        }
    }

    private void removeLeftoverContainers(String workspaceId) {
        for (WorkspaceContainerSummary leftoverContainer : workspaceContainerRuntime.findWorkspaceContainers(
                companyContext.requireCompanyId(), workspaceId)) {
            workspaceContainerRuntime.removeContainer(leftoverContainer.containerId());
        }
    }

    /** A failure never blocks the cleanup; the idle reaper removes orphan networks later. */
    private void removeWorkspaceNetworkQuietly(String workspaceId) {
        try {
            workspacePackageNetworkService.removeWorkspaceNetwork(workspaceId);
        } catch (WorkspaceContainerRuntimeException removeFailure) {
            LOGGER.warn("Network of workspace {} not removed yet: {}", workspaceId, removeFailure.getMessage());
        }
    }

    private void removeContainerQuietly(String containerId) {
        if (containerId == null) {
            return;
        }
        try {
            workspaceContainerRuntime.removeContainer(containerId);
        } catch (WorkspaceContainerRuntimeException removeFailure) {
            LOGGER.warn("Failed container was not removed: {}", removeFailure.getMessage());
        }
    }
}
