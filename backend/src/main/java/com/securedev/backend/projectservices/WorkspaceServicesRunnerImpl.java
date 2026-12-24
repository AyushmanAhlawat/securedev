package com.securedev.backend.projectservices;

import com.securedev.backend.disk.WorkspaceDiskLimits;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.company.CompanyFolders;
import com.securedev.backend.projectservices.dto.WorkspaceServicesStatusResponse;
import com.securedev.backend.runtime.ServiceContainerRequest;
import com.securedev.backend.runtime.ServiceContainerSpecFactory;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.runtime.WorkspaceContainerSpecRefusedException;
import com.securedev.backend.runtime.WorkspaceServiceContainerSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

@Service
public class WorkspaceServicesRunnerImpl implements WorkspaceServicesRunner {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceServicesRunnerImpl.class);
    private static final Pattern WORKSPACE_ID = Pattern.compile("^ws-[A-Za-z0-9-]{1,36}$");
    static final String IMAGE_NO_LONGER_APPROVED_REASON = "its image is no longer on the approved list";
    static final String IMAGE_NOT_PULLED_REASON = "its image could not be downloaded; it is tried again with the next terminal";
    static final String NOT_STARTED_REASON = "it could not be started; it is tried again with the next terminal";
    /** 0 = clean exit, 137/143 = stopped by SecureDev (KILL/TERM). Anything else: it crashed. */
    private static final Set<Integer> NORMAL_STOP_EXIT_CODES = Set.of(0, 137, 143);

    /** Last failure reason per workspace and service alias (fixed texts); cleared when the service runs. */
    private final WorkspaceServiceFailureStore workspaceServiceFailureStore;
    private final ProjectServicesService projectServicesService;
    private final ProjectServicesProperties projectServicesProperties;
    private final ServiceContainerSpecFactory serviceContainerSpecFactory;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final CompanyFolders companyFolders;
    private final CompanyContext companyContext;
    /** J5.1: a service whose data folder is over its limit is not started (a running one keeps running). */
    private final WorkspaceDiskLimits workspaceDiskLimits;

    public WorkspaceServicesRunnerImpl(ProjectServicesService projectServicesService,
                                       ProjectServicesProperties projectServicesProperties,
                                       ServiceContainerSpecFactory serviceContainerSpecFactory,
                                       WorkspaceContainerRuntime workspaceContainerRuntime,
                                       WorkspaceServiceFailureStore workspaceServiceFailureStore,
                                       CompanyFolders companyFolders,
                                       CompanyContext companyContext) {
        this(projectServicesService, projectServicesProperties, serviceContainerSpecFactory, workspaceContainerRuntime,
                workspaceServiceFailureStore, companyFolders, companyContext, WorkspaceDiskLimits.none());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public WorkspaceServicesRunnerImpl(ProjectServicesService projectServicesService,
                                       ProjectServicesProperties projectServicesProperties,
                                       ServiceContainerSpecFactory serviceContainerSpecFactory,
                                       WorkspaceContainerRuntime workspaceContainerRuntime,
                                       WorkspaceServiceFailureStore workspaceServiceFailureStore,
                                       CompanyFolders companyFolders,
                                       CompanyContext companyContext, WorkspaceDiskLimits workspaceDiskLimits) {
        this.workspaceDiskLimits = workspaceDiskLimits;
        this.companyContext = companyContext;
        this.workspaceServiceFailureStore = workspaceServiceFailureStore;
        this.projectServicesService = projectServicesService;
        this.projectServicesProperties = projectServicesProperties;
        this.serviceContainerSpecFactory = serviceContainerSpecFactory;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.companyFolders = companyFolders;
    }

    @Override
    public int ensureWorkspaceServicesRunning(String workspaceId, Long sharedProjectId, String workspaceContainerId,
                                              Path workspaceDirectory) {
        List<ProjectServicesDefinition.ProjectServiceEntry> confirmedServices = projectServicesService
                .findConfirmedProjectServices(sharedProjectId)
                .map(confirmed -> confirmed.definition().services())
                .orElse(List.of());
        List<WorkspaceServiceContainerSummary> existingServices =
                workspaceContainerRuntime.findWorkspaceServiceContainers(companyContext.requireCompanyId(), workspaceId);
        Set<String> keptContainerIds = new HashSet<>();
        for (ProjectServicesDefinition.ProjectServiceEntry service : confirmedServices) {
            ProjectServicesProperties.ApprovedServiceImage approvedImage =
                    projectServicesProperties.approvedImages().get(service.image());
            if (approvedImage == null) {
                recordFailure(workspaceId, service.alias(), IMAGE_NO_LONGER_APPROVED_REASON);
                continue;
            }
            if (workspaceDiskLimits.serviceDataOverLimit(workspaceId, service.alias())
                    && existingServices.stream().noneMatch(existing -> existing.alias().equals(service.alias()) && existing.running())) {
                recordFailure(workspaceId, service.alias(), WorkspaceDiskLimits.SERVICE_OVER_LIMIT_MESSAGE);
                continue;
            }
            try {
                keptContainerIds.add(ensureServiceRunning(workspaceId, workspaceContainerId, workspaceDirectory,
                        service, approvedImage, existingServices));
                workspaceServiceFailureStore.clearFailure(workspaceId, service.alias());
            } catch (WorkspaceContainerRuntimeException | WorkspaceContainerSpecRefusedException serviceFailure) {
                // Fixed, path-free texts only (runtime and factory messages are written that way).
                recordFailure(workspaceId, service.alias(), serviceFailure instanceof WorkspaceContainerSpecRefusedException
                        ? serviceFailure.getMessage()
                        : serviceFailure.getMessage() != null && serviceFailure.getMessage().contains("pull")
                                ? IMAGE_NOT_PULLED_REASON : NOT_STARTED_REASON);
            }
        }
        // No longer confirmed: removed (their data stays until the workspace is deleted).
        existingServices.stream()
                .filter(existing -> !keptContainerIds.contains(existing.containerId()))
                .filter(existing -> confirmedServices.stream().noneMatch(service -> service.alias().equals(existing.alias())))
                .forEach(removed -> workspaceContainerRuntime.removeContainer(removed.containerId()));
        return keptContainerIds.size();
    }

    /** @return the running container's id */
    private String ensureServiceRunning(String workspaceId, String workspaceContainerId, Path workspaceDirectory,
                                        ProjectServicesDefinition.ProjectServiceEntry service,
                                        ProjectServicesProperties.ApprovedServiceImage approvedImage,
                                        List<WorkspaceServiceContainerSummary> existingServices) {
        String fingerprint = fingerprintOf(service, approvedImage);
        Optional<WorkspaceServiceContainerSummary> current = existingServices.stream()
                .filter(existing -> service.alias().equals(existing.alias())
                        && fingerprint.equals(existing.fingerprint())
                        && workspaceContainerId.equals(existing.networkContainerId()))
                .findFirst();
        if (current.isPresent()) {
            if (!current.get().running()) {
                workspaceContainerRuntime.startContainer(current.get().containerId());
            }
            return current.get().containerId();
        }
        // Changed definition/image, or a new workspace container (its network is new): recreate.
        existingServices.stream().filter(existing -> service.alias().equals(existing.alias()))
                .forEach(stale -> workspaceContainerRuntime.removeContainer(stale.containerId()));
        String imageReference = ProjectServicesProperties.ApprovedServiceImage.repositoryOf(service.image())
                + "@" + approvedImage.digest();
        workspaceContainerRuntime.ensureImagePresent(imageReference);
        return workspaceContainerRuntime.startServiceContainer(
                serviceContainerSpecFactory.createServiceContainerSpec(requestOf(workspaceId, workspaceContainerId,
                        workspaceDirectory, service, approvedImage, imageReference, fingerprint)));
    }

    private void recordFailure(String workspaceId, String alias, String safeReason) {
        // Durable (Feature C2): after a restart the status still says why, instead of NOT_STARTED.
        workspaceServiceFailureStore.recordFailure(workspaceId, alias, safeReason);
        LOGGER.warn("Workspace {}: service {} failed ({})", workspaceId, alias, safeReason);
    }

    @Override
    public WorkspaceServicesStatusResponse servicesStatus(String workspaceId, Long sharedProjectId) {
        Optional<ConfirmedProjectServices> confirmed = projectServicesService.findConfirmedProjectServices(sharedProjectId);
        if (confirmed.isEmpty()) {
            return new WorkspaceServicesStatusResponse(workspaceId, null, List.of());
        }
        List<WorkspaceServiceContainerSummary> existingServices =
                workspaceContainerRuntime.findWorkspaceServiceContainers(companyContext.requireCompanyId(), workspaceId);
        Map<String, String> failureReasons = workspaceServiceFailureStore.failureReasons(workspaceId);
        List<WorkspaceServicesStatusResponse.ServiceStatusResponse> services = new java.util.ArrayList<>();
        for (ProjectServicesDefinition.ProjectServiceEntry service : confirmed.get().definition().services()) {
            ProjectServicesProperties.ApprovedServiceImage approvedImage =
                    projectServicesProperties.approvedImages().get(service.image());
            int port = approvedImage == null ? 0 : approvedImage.port();
            Optional<WorkspaceServiceContainerSummary> container = existingServices.stream()
                    .filter(existing -> service.alias().equals(existing.alias())).findFirst();
            WorkspaceServiceState state;
            String reason = failureReasons.get(service.alias());
            if (reason != null) {
                state = WorkspaceServiceState.FAILED;
            } else if (container.isEmpty()) {
                state = WorkspaceServiceState.NOT_STARTED;
            } else if (container.get().running()) {
                state = WorkspaceServiceState.RUNNING;
            } else if (container.get().exitCode() != null && !NORMAL_STOP_EXIT_CODES.contains(container.get().exitCode())) {
                state = WorkspaceServiceState.FAILED;
                reason = "stopped unexpectedly (exit code " + container.get().exitCode() + ")";
            } else {
                state = WorkspaceServiceState.STOPPED;
            }
            services.add(new WorkspaceServicesStatusResponse.ServiceStatusResponse(service.alias(), service.image(),
                    port, state.name(), reason));
        }
        return new WorkspaceServicesStatusResponse(workspaceId, confirmed.get().version(), services);
    }

    private ServiceContainerRequest requestOf(String workspaceId, String workspaceContainerId, Path workspaceDirectory,
                                              ProjectServicesDefinition.ProjectServiceEntry service,
                                              ProjectServicesProperties.ApprovedServiceImage approvedImage,
                                              String imageReference, String fingerprint) {
        Path initFile = null;
        if (service.init() != null && approvedImage.initDirectory() != null && workspaceDirectory != null) {
            Path candidate = workspaceDirectory.resolve(service.init()).normalize();
            // Sparse workspaces may not have it: then the service simply starts without it.
            if (candidate.startsWith(workspaceDirectory) && Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) {
                initFile = candidate;
            }
        }
        return new ServiceContainerRequest(companyContext.requireCompanyId(), workspaceId, service.alias(), imageReference, workspaceContainerId,
                approvedImage.containerUser(), service.env(), approvedImage.command(), serviceDataRoot(),
                serviceDataRoot().resolve(workspaceId).resolve(service.alias()), approvedImage.dataPath(),
                approvedImage.tmpfsPaths(), initFile, approvedImage.initDirectory(), workspaceDirectory,
                projectServicesProperties.serviceCpuLimit(), projectServicesProperties.serviceMemoryBytes(),
                projectServicesProperties.servicePidsLimit(), fingerprint);
    }

    /** Feature O1: dev databases live in the current company's folder (data/&lt;companyId&gt;/service-data). */
    private Path serviceDataRoot() {
        return companyFolders.currentCompanyFolderOf(CompanyFolders.SERVICE_DATA);
    }

    @Override
    public void stopWorkspaceServices(String workspaceId) {
        workspaceContainerRuntime.findWorkspaceServiceContainers(companyContext.requireCompanyId(), workspaceId)
                .forEach(service -> workspaceContainerRuntime.stopContainer(service.containerId()));
    }

    @Override
    public void removeWorkspaceServices(String workspaceId) {
        workspaceServiceFailureStore.clearWorkspace(workspaceId);
        workspaceContainerRuntime.findWorkspaceServiceContainers(companyContext.requireCompanyId(), workspaceId)
                .forEach(service -> workspaceContainerRuntime.removeContainer(service.containerId()));
    }

    @Override
    public boolean deleteWorkspaceServiceData(String workspaceId) {
        if (workspaceId == null || !WORKSPACE_ID.matcher(workspaceId).matches()) {
            LOGGER.error("Service data not deleted: invalid workspace id");
            return false;
        }
        Path workspaceServiceData = serviceDataRoot().resolve(workspaceId);
        if (!Files.exists(workspaceServiceData, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        try {
            // The folder itself (or a link with its name) must sit directly in the real root.
            if (!workspaceServiceData.getParent().toRealPath().equals(serviceDataRoot().toRealPath())) {
                LOGGER.error("Service data of {} not deleted: it is outside the service data root", workspaceId);
                return false;
            }
            return FileSystemUtils.deleteRecursively(workspaceServiceData);
        } catch (IOException ioException) {
            LOGGER.warn("Service data of {} not fully deleted ({})", workspaceId, ioException.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public Map<String, String> confirmedWorkspaceEnvironment(Long sharedProjectId) {
        return projectServicesService.findConfirmedProjectServices(sharedProjectId)
                .map(confirmed -> confirmed.definition().env())
                .orElse(Map.of());
    }

    /** Image digest + run settings + the service's env and init: any change → a new container. Hash only. */
    static String fingerprintOf(ProjectServicesDefinition.ProjectServiceEntry service,
                                ProjectServicesProperties.ApprovedServiceImage approvedImage) {
        StringBuilder source = new StringBuilder(service.image()).append('\n').append(approvedImage).append('\n')
                .append(service.alias()).append('\n').append(service.init()).append('\n');
        service.env().forEach((name, value) -> source.append(name).append('=').append(value).append('\n'));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(source.toString().getBytes(StandardCharsets.UTF_8))).substring(0, 32);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is not available", impossible);
        }
    }
}
