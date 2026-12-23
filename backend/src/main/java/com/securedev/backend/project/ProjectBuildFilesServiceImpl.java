package com.securedev.backend.project;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.project.dto.ProjectBuildFilesResponse;
import com.securedev.backend.project.dto.UpdateProjectBuildFilesRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class ProjectBuildFilesServiceImpl implements ProjectBuildFilesService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProjectBuildFilesServiceImpl.class);
    /** One root-level name: no "/" or "\\", so never a path. */
    private static final Pattern BUILD_FILE_NAME_PATTERN =
            Pattern.compile("^[A-Za-z0-9._-]{1," + ProjectBuildFiles.MAX_FILE_NAME_LENGTH + "}$");

    private final ProjectBuildFilesRepository projectBuildFilesRepository;
    private final SharedProjectRepository sharedProjectRepository;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final RepositoryMirrorService repositoryMirrorService;
    private final GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;
    private final AuditService auditService;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final TransactionTemplate transactionTemplate;
    private final CompanyContext companyContext;
    private final PermissionService permissionService;

    public ProjectBuildFilesServiceImpl(ProjectBuildFilesRepository projectBuildFilesRepository,
                                        SharedProjectRepository sharedProjectRepository,
                                        ProjectAccessPolicy projectAccessPolicy,
                                        RepositoryMirrorService repositoryMirrorService,
                                        GithubAppInstallationTokenProvider githubAppInstallationTokenProvider,
                                        AuditService auditService,
                                        ApplicationEventPublisher applicationEventPublisher,
                                        PlatformTransactionManager platformTransactionManager,
                                        CompanyContext companyContext,
                                        PermissionService permissionService) {
        this.permissionService = permissionService;
        this.companyContext = companyContext;
        this.projectBuildFilesRepository = projectBuildFilesRepository;
        this.sharedProjectRepository = sharedProjectRepository;
        this.projectAccessPolicy = projectAccessPolicy;
        this.repositoryMirrorService = repositoryMirrorService;
        this.githubAppInstallationTokenProvider = githubAppInstallationTokenProvider;
        this.auditService = auditService;
        this.applicationEventPublisher = applicationEventPublisher;
        this.transactionTemplate = new TransactionTemplate(platformTransactionManager);
    }

    @Override
    public ProjectBuildFilesResponse getProjectBuildFiles(Long actingUserAccountId, Long sharedProjectId) {
        projectAccessPolicy.requireProjectMembership(actingUserAccountId, sharedProjectId);
        return toResponse(sharedProjectId);
    }

    /** The mirror refresh (network) runs OUTSIDE the database transaction; only the save is transactional. */
    @Override
    public ProjectBuildFilesResponse updateProjectBuildFiles(Long actingUserAccountId, Long sharedProjectId,
                                                             UpdateProjectBuildFilesRequest request) {
        projectAccessPolicy.requireProjectAccess(actingUserAccountId, sharedProjectId);
        if (!permissionService.hasProjectPermission(actingUserAccountId, sharedProjectId,
                Permission.PROJECT_SETTINGS_MANAGE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role does not allow changing the build files");
        }
        List<String> buildFileNames = requireValidBuildFileNames(request.fileNames());
        SharedProject sharedProject = sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
        refreshMirror(sharedProject);
        for (String buildFileName : buildFileNames) {
            if (!repositoryMirrorService.hasRegularRootFileAtBranch(sharedProjectId,
                    sharedProject.getDefaultBranchName(), buildFileName)) {
                // The name passed the strict pattern above, so it is safe to echo.
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Not a file in the default branch: " + buildFileName);
            }
        }
        transactionTemplate.executeWithoutResult(transactionStatus ->
                saveBuildFiles(sharedProjectId, buildFileNames, actingUserAccountId));
        return toResponse(sharedProjectId);
    }

    /** At most 20, each a single root-level name; no "..", no ".git", no duplicates. */
    private static List<String> requireValidBuildFileNames(List<String> requestedFileNames) {
        Set<String> seenFileNames = new HashSet<>();
        for (String requestedFileName : requestedFileNames) {
            if (requestedFileName == null || !BUILD_FILE_NAME_PATTERN.matcher(requestedFileName).matches()
                    || requestedFileName.contains("..") || ".".equals(requestedFileName)
                    || ".git".equals(requestedFileName.toLowerCase(Locale.ROOT))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid build file name");
            }
            if (!seenFileNames.add(requestedFileName)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Each build file may be listed once");
            }
        }
        return List.copyOf(requestedFileNames);
    }

    /** Short-lived App token, used for this fetch only; failures are logged by class name only. */
    private void refreshMirror(SharedProject sharedProject) {
        try {
            String repositoryAccessToken = githubAppInstallationTokenProvider.getRepositoryAccessToken(
                    sharedProject.getGithubAppInstallationId(), sharedProject.getGithubRepoName());
            repositoryMirrorService.ensureFreshRepositoryMirror(sharedProject.getSharedProjectId(),
                    sharedProject.getGithubRepoFullName(), repositoryAccessToken);
        } catch (RuntimeException mirrorFailure) {
            LOGGER.warn("Project {}: mirror not refreshed for build files ({})", sharedProject.getSharedProjectId(),
                    mirrorFailure.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Could not check the repository right now. Please try again later.");
        }
    }

    private void saveBuildFiles(Long sharedProjectId, List<String> buildFileNames, Long actingUserAccountId) {
        ProjectBuildFiles projectBuildFiles = projectBuildFilesRepository.findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId)
                .orElseGet(() -> new ProjectBuildFiles(companyContext.requireCompanyId(), sharedProjectId, actingUserAccountId));
        String previousDescription = describe(projectBuildFiles.getFileNames());
        projectBuildFiles.replaceFileNames(buildFileNames, actingUserAccountId, Instant.now());
        projectBuildFilesRepository.saveAndFlush(projectBuildFiles);
        auditService.recordAuditEvent(AuditEventType.BUILD_FILES_CHANGED, actingUserAccountId, sharedProjectId,
                previousDescription + " -> " + describe(buildFileNames));
        // Handled after the commit: existing folder-member workspaces get the new files (or lose removed ones).
        applicationEventPublisher.publishEvent(new ProjectBuildFilesChangedEvent(sharedProjectId));
    }

    private ProjectBuildFilesResponse toResponse(Long sharedProjectId) {
        return projectBuildFilesRepository.findByCompanyIdAndSharedProjectId(companyContext.requireCompanyId(), sharedProjectId)
                .map(projectBuildFiles -> new ProjectBuildFilesResponse(sharedProjectId,
                        projectBuildFiles.getFileNames(), projectBuildFiles.getUpdatedAt()))
                .orElseGet(() -> new ProjectBuildFilesResponse(sharedProjectId, List.of(), null));
    }

    private static String describe(List<String> fileNames) {
        return fileNames.isEmpty() ? "none" : String.join(", ", fileNames);
    }
}
