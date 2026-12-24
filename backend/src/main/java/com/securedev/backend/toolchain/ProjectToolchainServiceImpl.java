package com.securedev.backend.toolchain;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectAccessPolicy;
import com.securedev.backend.toolchain.dto.ConfirmedToolchainResponse;
import com.securedev.backend.toolchain.dto.ProjectToolchainsResponse;
import com.securedev.backend.toolchain.dto.ProposedToolchainResponse;
import com.securedev.backend.toolchain.dto.ToolchainVersionRequest;
import com.securedev.backend.toolchain.dto.UpdateProjectToolchainsRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

@Service
public class ProjectToolchainServiceImpl implements ProjectToolchainService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProjectToolchainServiceImpl.class);
    static final String TOOLCHAIN_NOT_READY_MESSAGE = "Toolchain not ready";
    private static final String NOT_INSTALLED = "NOT_INSTALLED";

    private final ProjectToolchainRepository projectToolchainRepository;
    private final ProjectToolchainSettingsRepository projectToolchainSettingsRepository;
    private final ToolchainInstallService toolchainInstallService;
    private final MiseInstallerRunner miseInstallerRunner;
    private final ToolchainStoreLocator toolchainStoreLocator;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final AuditService auditService;
    private final ToolchainProperties toolchainProperties;
    private final TransactionTemplate transactionTemplate;
    private final CompanyContext companyContext;
    private final PermissionService permissionService;

    public ProjectToolchainServiceImpl(ProjectToolchainRepository projectToolchainRepository,
                                       ProjectToolchainSettingsRepository projectToolchainSettingsRepository,
                                       ToolchainInstallService toolchainInstallService,
                                       MiseInstallerRunner miseInstallerRunner,
                                       ToolchainStoreLocator toolchainStoreLocator,
                                       ProjectAccessPolicy projectAccessPolicy,
                                       AuditService auditService,
                                       ToolchainProperties toolchainProperties,
                                       PlatformTransactionManager platformTransactionManager,
                                       CompanyContext companyContext,
                                       PermissionService permissionService) {
        this.permissionService = permissionService;
        this.companyContext = companyContext;
        this.projectToolchainRepository = projectToolchainRepository;
        this.projectToolchainSettingsRepository = projectToolchainSettingsRepository;
        this.toolchainInstallService = toolchainInstallService;
        this.miseInstallerRunner = miseInstallerRunner;
        this.toolchainStoreLocator = toolchainStoreLocator;
        this.projectAccessPolicy = projectAccessPolicy;
        this.auditService = auditService;
        this.toolchainProperties = toolchainProperties;
        this.transactionTemplate = new TransactionTemplate(platformTransactionManager);
    }

    @Override
    public ProjectToolchainsResponse getProjectToolchains(Long actingUserAccountId, Long sharedProjectId) {
        projectAccessPolicy.requireProjectMembership(actingUserAccountId, sharedProjectId);
        return toProjectToolchainsResponse(sharedProjectId);
    }

    /** Docker runs (resolve) happen OUTSIDE the database transaction; only the save is transactional. */
    @Override
    public ProjectToolchainsResponse updateProjectToolchains(Long actingUserAccountId, Long sharedProjectId,
                                                             UpdateProjectToolchainsRequest request) {
        projectAccessPolicy.requireProjectAccess(actingUserAccountId, sharedProjectId);
        if (!permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId,
                Permission.PROJECT_SETTINGS_MANAGE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role does not allow changing the toolchains");
        }
        List<ToolchainVersionRequest> requestedToolchains = requireApprovedToolchains(request.toolchains());
        List<ProjectToolchain> confirmedToolchains = new ArrayList<>();
        for (ToolchainVersionRequest requestedToolchain : requestedToolchains) {
            String exactVersion = resolveExactVersion(requestedToolchain.tool(), requestedToolchain.version());
            confirmedToolchains.add(ProjectToolchain.confirmed(companyContext.requireCompanyId(), sharedProjectId, requestedToolchain.tool(),
                    requestedToolchain.version(), exactVersion, actingUserAccountId));
        }
        transactionTemplate.executeWithoutResult(transactionStatus -> saveConfirmedToolchains(
                sharedProjectId, confirmedToolchains, request.tauriImageEnabled(), actingUserAccountId));
        for (ProjectToolchain confirmedToolchain : confirmedToolchains) {
            toolchainInstallService.requestToolchainInstall(confirmedToolchain.getToolName(),
                    confirmedToolchain.getExactVersion(), actingUserAccountId, sharedProjectId);
        }
        return toProjectToolchainsResponse(sharedProjectId);
    }

    /** Supported tool, each tool once, version allowed by the admin's list ("22" allows "22", "22.11", "22.11.0"). */
    private List<ToolchainVersionRequest> requireApprovedToolchains(List<ToolchainVersionRequest> requestedToolchains) {
        Set<String> seenToolNames = new HashSet<>();
        for (ToolchainVersionRequest requestedToolchain : requestedToolchains) {
            String toolName = requestedToolchain.tool();
            if (!ToolchainToolNames.isSupportedTool(toolName)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported tool");
            }
            if (!seenToolNames.add(toolName)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Each tool may be listed once");
            }
            if (!ToolchainToolNames.isValidRequestedVersion(toolName, requestedToolchain.version())
                    || !isApproved(toolName, requestedToolchain.version())) {
                // Tool name is validated above; the version is not echoed back.
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This " + toolName + " version is not approved");
            }
        }
        return requestedToolchains;
    }

    private boolean isApproved(String toolName, String requestedVersion) {
        return toolchainProperties.approvedVersions().getOrDefault(toolName, List.of()).stream()
                .anyMatch(approvedVersion -> isWithinApprovedVersion(requestedVersion, approvedVersion));
    }

    private static boolean isWithinApprovedVersion(String version, String approvedVersion) {
        return version.equals(approvedVersion) || version.startsWith(approvedVersion + ".");
    }

    private String resolveExactVersion(String toolName, String requestedVersion) {
        try {
            String exactVersion = miseInstallerRunner.resolveExactVersion(toolName, requestedVersion);
            boolean matchesRequest = ToolchainToolNames.STABLE_CHANNEL.equals(requestedVersion)
                    || isWithinApprovedVersion(exactVersion, requestedVersion);
            if (!matchesRequest || !isApproved(toolName, exactVersionOrStable(toolName, requestedVersion, exactVersion))) {
                throw new ToolchainInstallerException("Resolved version is outside the request");
            }
            return exactVersion;
        } catch (ToolchainInstallerException installerFailure) {
            LOGGER.warn("Could not resolve {} {}: {}", toolName, requestedVersion, installerFailure.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Could not resolve toolchain versions right now. Please try again later.");
        }
    }

    /** Rust "stable" is approved as a channel, not by number. */
    private static String exactVersionOrStable(String toolName, String requestedVersion, String exactVersion) {
        return ToolchainToolNames.RUST.equals(toolName) && ToolchainToolNames.STABLE_CHANNEL.equals(requestedVersion)
                ? requestedVersion
                : exactVersion;
    }

    private void saveConfirmedToolchains(Long sharedProjectId, List<ProjectToolchain> confirmedToolchains,
                                         boolean tauriImageEnabled, Long actingUserAccountId) {
        String previousDescription = describeConfirmed(sharedProjectId);
        boolean previousTauriImageEnabled = isTauriImageEnabled(sharedProjectId);
        projectToolchainRepository.deleteAllOfProjectInState(companyContext.requireCompanyId(), sharedProjectId, ProjectToolchainState.CONFIRMED);
        projectToolchainRepository.saveAll(confirmedToolchains);
        ProjectToolchainSettings projectToolchainSettings = projectToolchainSettingsRepository
                .findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId)
                .orElseGet(() -> new ProjectToolchainSettings(companyContext.requireCompanyId(), sharedProjectId, tauriImageEnabled, actingUserAccountId));
        projectToolchainSettings.changeTauriImageEnabled(tauriImageEnabled, actingUserAccountId);
        projectToolchainSettingsRepository.save(projectToolchainSettings);
        auditService.recordAuditEvent(AuditEventType.PROJECT_TOOLCHAINS_CHANGED, actingUserAccountId, sharedProjectId,
                previousDescription + " -> " + describe(confirmedToolchains)
                        + ", tauri " + onOff(previousTauriImageEnabled) + " -> " + onOff(tauriImageEnabled));
    }

    @Override
    public void replaceProposedToolchains(Long sharedProjectId, Map<String, String> proposedRequestedVersions) {
        transactionTemplate.executeWithoutResult(transactionStatus -> {
            projectToolchainRepository.deleteAllOfProjectInState(companyContext.requireCompanyId(), sharedProjectId, ProjectToolchainState.PROPOSED);
            List<ProjectToolchain> proposedToolchains = new TreeMap<>(proposedRequestedVersions).entrySet().stream()
                    .filter(entry -> ToolchainToolNames.isSupportedTool(entry.getKey())
                            && ToolchainToolNames.isValidRequestedVersion(entry.getKey(), entry.getValue()))
                    .map(entry -> ProjectToolchain.proposed(companyContext.requireCompanyId(), sharedProjectId, entry.getKey(), entry.getValue()))
                    .toList();
            projectToolchainRepository.saveAll(proposedToolchains);
        });
    }

    @Override
    public boolean proposeMissingToolchain(Long sharedProjectId, String toolName, String requestedVersion) {
        if (!ToolchainToolNames.isSupportedTool(toolName) || !ToolchainToolNames.isValidRequestedVersion(toolName, requestedVersion)) {
            return false;
        }
        Boolean added = transactionTemplate.execute(transactionStatus -> {
            Long companyId = companyContext.requireCompanyId();
            for (ProjectToolchainState state : ProjectToolchainState.values()) {
                if (projectToolchainRepository.findAllByCompanyIdAndSharedProjectIdAndStateOrderByToolName(companyId,
                        sharedProjectId, state).stream().anyMatch(toolchain -> toolchain.getToolName().equals(toolName))) {
                    return false;
                }
            }
            projectToolchainRepository.save(ProjectToolchain.proposed(companyId, sharedProjectId, toolName, requestedVersion));
            return true;
        });
        return Boolean.TRUE.equals(added);
    }

    @Override
    public WorkspaceToolchainLayout requireReadyWorkspaceToolchain(Long sharedProjectId) {
        List<ProjectToolchain> confirmedToolchains = confirmedToolchainsOf(sharedProjectId);
        List<String> containerBinDirectories = new ArrayList<>();
        for (ProjectToolchain confirmedToolchain : confirmedToolchains) {
            ToolchainInstall readyInstall = findReadyInstall(confirmedToolchain)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, TOOLCHAIN_NOT_READY_MESSAGE));
            containerBinDirectories.add(toolchainStoreLocator.containerBinDirectoryOf(readyInstall.getToolName(),
                    readyInstall.getToolVersion(), readyInstall.getBinRelativePath()));
        }
        confirmedToolchains.forEach(confirmedToolchain -> toolchainInstallService.markToolchainInstallUsed(
                confirmedToolchain.getToolName(), confirmedToolchain.getExactVersion()));
        boolean rustConfirmed = confirmedToolchains.stream()
                .anyMatch(confirmedToolchain -> ToolchainToolNames.RUST.equals(confirmedToolchain.getToolName()));
        return new WorkspaceToolchainLayout(toolchainStoreLocator.architectureStoreDirectory(), containerBinDirectories,
                rustConfirmed && isTauriImageEnabled(sharedProjectId));
    }

    /** READY in the database AND still on disk. */
    private Optional<ToolchainInstall> findReadyInstall(ProjectToolchain confirmedToolchain) {
        return toolchainInstallService
                .findToolchainInstall(confirmedToolchain.getToolName(), confirmedToolchain.getExactVersion())
                .filter(this::isReadyOnDisk);
    }

    private boolean isReadyOnDisk(ToolchainInstall toolchainInstall) {
        return toolchainInstall.getState() == ToolchainInstallState.READY
                && Files.isDirectory(toolchainStoreLocator.installDirectoryOf(toolchainInstall.getToolName(),
                toolchainInstall.getToolVersion()), LinkOption.NOFOLLOW_LINKS);
    }

    /**
     * I-B1: each confirmed tool's install is looked up ONCE; its shown state and toolchainReady come from that same
     * lookup (an install finishing meanwhile can no longer give "ready" next to a tool still shown INSTALLING).
     */
    private ProjectToolchainsResponse toProjectToolchainsResponse(Long sharedProjectId) {
        List<ProjectToolchain> confirmedToolchains = confirmedToolchainsOf(sharedProjectId);
        List<ConfirmedToolchainResponse> confirmedResponses = new java.util.ArrayList<>();
        boolean toolchainReady = true;
        for (ProjectToolchain confirmedToolchain : confirmedToolchains) {
            Optional<ToolchainInstall> install = toolchainInstallService.findToolchainInstall(
                    confirmedToolchain.getToolName(), confirmedToolchain.getExactVersion());
            toolchainReady &= install.filter(this::isReadyOnDisk).isPresent();
            confirmedResponses.add(new ConfirmedToolchainResponse(confirmedToolchain.getToolName(),
                    confirmedToolchain.getRequestedVersion(), confirmedToolchain.getExactVersion(),
                    install.map(toolchainInstall -> toolchainInstall.getState().name()).orElse(NOT_INSTALLED),
                    confirmedToolchain.getConfirmedByUserAccountId(), confirmedToolchain.getConfirmedAt()));
        }
        List<ProposedToolchainResponse> proposedResponses = projectToolchainRepository
                .findAllByCompanyIdAndSharedProjectIdAndStateOrderByToolName(companyContext.requireCompanyId(), sharedProjectId, ProjectToolchainState.PROPOSED)
                .stream()
                .map(proposedToolchain -> new ProposedToolchainResponse(proposedToolchain.getToolName(),
                        proposedToolchain.getRequestedVersion()))
                .toList();
        return new ProjectToolchainsResponse(sharedProjectId, confirmedResponses, proposedResponses,
                isTauriImageEnabled(sharedProjectId), toolchainReady, new TreeMap<>(toolchainProperties.approvedVersions()));
    }

    private List<ProjectToolchain> confirmedToolchainsOf(Long sharedProjectId) {
        return projectToolchainRepository.findAllByCompanyIdAndSharedProjectIdAndStateOrderByToolName(companyContext.requireCompanyId(), 
                sharedProjectId, ProjectToolchainState.CONFIRMED);
    }

    private boolean isTauriImageEnabled(Long sharedProjectId) {
        return projectToolchainSettingsRepository.findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId)
                .map(ProjectToolchainSettings::isTauriImageEnabled)
                .orElse(false);
    }

    private String describeConfirmed(Long sharedProjectId) {
        return describe(confirmedToolchainsOf(sharedProjectId));
    }

    private static String describe(List<ProjectToolchain> projectToolchains) {
        return projectToolchains.isEmpty()
                ? "none"
                : projectToolchains.stream()
                        .map(projectToolchain -> projectToolchain.getToolName() + "@" + projectToolchain.getExactVersion())
                        .sorted()
                        .collect(Collectors.joining(", "));
    }

    private static String onOff(boolean enabled) {
        return enabled ? "on" : "off";
    }
}
