package com.securedev.backend.githubwebhook;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.config.GithubWebhookAsyncConfig;
import com.securedev.backend.git.GitAuthenticationFailedException;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.githubapp.GithubAppInstallationTokenProvider;
import com.securedev.backend.githubwebhook.dto.GithubInstallationEventPayload;
import com.securedev.backend.githubwebhook.dto.GithubInstallationRepositoriesEventPayload;
import com.securedev.backend.githubwebhook.dto.GithubPushEventPayload;
import com.securedev.backend.githubwebhook.dto.GithubWebhookInstallation;
import com.securedev.backend.githubwebhook.dto.GithubWebhookRepository;
import com.securedev.backend.project.GithubLinkedProject;
import com.securedev.backend.toolchain.ProjectToolchainProposalService;
import com.securedev.backend.project.SharedProjectAppAccessService;
import com.securedev.backend.project.SharedProjectStatus;
import com.securedev.backend.projectservices.ProjectServicesProposalService;
import com.securedev.backend.testgate.ProjectTestProposalService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

@Service
public class GithubWebhookProcessingServiceImpl implements GithubWebhookProcessingService {

    static final String UNKNOWN_INSTALLATION = "installation not linked to any company";

    private static final Logger LOGGER = LoggerFactory.getLogger(GithubWebhookProcessingServiceImpl.class);

    /** Only well-formed values from the payload are stored on the delivery row. */
    private static final Pattern GITHUB_REPO_FULL_NAME_PATTERN =
            Pattern.compile("^[A-Za-z0-9-]{1,39}/[A-Za-z0-9._-]{1,100}$");
    private static final Pattern GITHUB_WEBHOOK_ACTION_PATTERN = Pattern.compile("^[a-z_]{1,64}$");

    private final ObjectMapper objectMapper;
    private final GithubWebhookDeliveryRepository githubWebhookDeliveryRepository;
    private final SharedProjectAppAccessService sharedProjectAppAccessService;
    private final GithubAppInstallationTokenProvider githubAppInstallationTokenProvider;
    private final RepositoryMirrorService repositoryMirrorService;
    private final RepositoryMirrorRefreshCoordinator repositoryMirrorRefreshCoordinator;
    private final AuditService auditService;
    private final ProjectToolchainProposalService projectToolchainProposalService;
    private final ProjectServicesProposalService projectServicesProposalService;
    private final ProjectTestProposalService projectTestProposalService;
    private final DefaultBranchUpdateTracker defaultBranchUpdateTracker;
    private final ApplicationEventPublisher applicationEventPublisher;
    /** Each DB step is its own short transaction (we run after the request's transaction committed). */
    private final TransactionTemplate newTransactionTemplate;
    private final CompanyContext companyContext;

    public GithubWebhookProcessingServiceImpl(ObjectMapper objectMapper,
                                              GithubWebhookDeliveryRepository githubWebhookDeliveryRepository,
                                              SharedProjectAppAccessService sharedProjectAppAccessService,
                                              GithubAppInstallationTokenProvider githubAppInstallationTokenProvider,
                                              RepositoryMirrorService repositoryMirrorService,
                                              RepositoryMirrorRefreshCoordinator repositoryMirrorRefreshCoordinator,
                                              AuditService auditService,
                                              ProjectToolchainProposalService projectToolchainProposalService,
                                              ProjectServicesProposalService projectServicesProposalService,
                                              ProjectTestProposalService projectTestProposalService,
                                              DefaultBranchUpdateTracker defaultBranchUpdateTracker,
                                              ApplicationEventPublisher applicationEventPublisher,
                                              PlatformTransactionManager transactionManager,
                                              CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.objectMapper = objectMapper;
        this.githubWebhookDeliveryRepository = githubWebhookDeliveryRepository;
        this.sharedProjectAppAccessService = sharedProjectAppAccessService;
        this.githubAppInstallationTokenProvider = githubAppInstallationTokenProvider;
        this.repositoryMirrorService = repositoryMirrorService;
        this.repositoryMirrorRefreshCoordinator = repositoryMirrorRefreshCoordinator;
        this.auditService = auditService;
        this.projectToolchainProposalService = projectToolchainProposalService;
        this.projectServicesProposalService = projectServicesProposalService;
        this.projectTestProposalService = projectTestProposalService;
        this.defaultBranchUpdateTracker = defaultBranchUpdateTracker;
        this.applicationEventPublisher = applicationEventPublisher;
        this.newTransactionTemplate = new TransactionTemplate(transactionManager);
        this.newTransactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    @Async(GithubWebhookAsyncConfig.GITHUB_WEBHOOK_EXECUTOR)
    public void processDelivery(GithubWebhookReceivedEvent githubWebhookReceivedEvent) {
        String deliveryId = githubWebhookReceivedEvent.deliveryId();
        DeliveryOutcome deliveryOutcome;
        try {
            deliveryOutcome = routeDelivery(githubWebhookReceivedEvent);
        } catch (RuntimeException processingFailure) {
            // Class name only: parser/git messages could quote payload text.
            LOGGER.warn("Webhook delivery {} ({}) failed: {}", deliveryId, githubWebhookReceivedEvent.eventType(),
                    processingFailure.getClass().getSimpleName());
            deliveryOutcome = DeliveryOutcome.failed(toSafeFailureReason(processingFailure));
        }
        finishDelivery(deliveryId, deliveryOutcome);
    }

    @Override
    public void markDeliveryFailed(String deliveryId, String safeFailureReason) {
        finishDelivery(deliveryId, DeliveryOutcome.failed(safeFailureReason));
    }

    private DeliveryOutcome routeDelivery(GithubWebhookReceivedEvent githubWebhookReceivedEvent) {
        byte[] rawRequestBody = githubWebhookReceivedEvent.rawRequestBody();
        return switch (githubWebhookReceivedEvent.eventType()) {
            case "push" -> handlePush(githubWebhookReceivedEvent.deliveryId(),
                    objectMapper.readValue(rawRequestBody, GithubPushEventPayload.class));
            case "installation" -> handleInstallation(
                    objectMapper.readValue(rawRequestBody, GithubInstallationEventPayload.class));
            case "installation_repositories" -> handleInstallationRepositories(
                    objectMapper.readValue(rawRequestBody, GithubInstallationRepositoriesEventPayload.class));
            default -> DeliveryOutcome.ignored("event not handled", null, null, null);
        };
    }

    /** Refreshes the mirror of the ACTIVE project whose repo AND installation both match the payload. */
    private DeliveryOutcome handlePush(String deliveryId, GithubPushEventPayload githubPushEventPayload) {
        Long installationId = installationIdOf(githubPushEventPayload.installation());
        String githubRepoFullName = safeRepoFullNameOf(githubPushEventPayload.repository());
        if (installationId == null || githubRepoFullName == null) {
            return DeliveryOutcome.ignored("missing repository or installation", null, installationId, githubRepoFullName);
        }
        if (isUnknownInstallation(installationId, "push")) {
            return DeliveryOutcome.ignored(UNKNOWN_INSTALLATION, null, installationId, githubRepoFullName);
        }
        Optional<GithubLinkedProject> linkedProject =
                sharedProjectAppAccessService.findActiveProjectForRepository(installationId, githubRepoFullName);
        if (linkedProject.isEmpty()) {
            return DeliveryOutcome.ignored("no active project for this repository and installation",
                    null, installationId, githubRepoFullName);
        }

        // No session here: the rest runs in the project's company.
        return companyContext.callAs(linkedProject.get().companyId(), () -> handlePushForProject(
                deliveryId, githubPushEventPayload, linkedProject.get(), installationId, githubRepoFullName));
    }

    private DeliveryOutcome handlePushForProject(String deliveryId, GithubPushEventPayload githubPushEventPayload,
                                                 GithubLinkedProject linkedProject, Long installationId,
                                                 String githubRepoFullName) {
        // GitHub's current default branch first: a push to a just-renamed default branch must count as one.
        GithubLinkedProject currentProject = adoptGithubDefaultBranch(linkedProject,
                githubPushEventPayload.repository().defaultBranch());
        boolean defaultBranchPush = ("refs/heads/" + currentProject.defaultBranchName())
                .equals(githubPushEventPayload.ref());
        if (defaultBranchPush) {
            rememberDefaultBranchUpdate(currentProject, githubPushEventPayload, deliveryId);
        }
        AtomicBoolean mirrorWasFetched = new AtomicBoolean();
        MirrorRefreshRequestOutcome mirrorRefreshRequestOutcome = repositoryMirrorRefreshCoordinator.requestRefresh(
                currentProject.sharedProjectId(),
                companyContext.inCurrentCompany(
                        () -> mirrorWasFetched.set(refreshProjectMirror(currentProject, deliveryId, defaultBranchPush))));
        return switch (mirrorRefreshRequestOutcome) {
            case RAN -> mirrorWasFetched.get()
                    ? DeliveryOutcome.processed(null, null, installationId, githubRepoFullName)
                    : DeliveryOutcome.ignored("no mirror yet (the first workspace will clone it)",
                            null, installationId, githubRepoFullName);
            case QUEUED -> DeliveryOutcome.processed("refresh queued behind a running one",
                    null, installationId, githubRepoFullName);
            case COALESCED -> DeliveryOutcome.processed("merged into an already queued refresh",
                    null, installationId, githubRepoFullName);
        };
    }

    /**
     * @return true if the mirror was fetched (false: no mirror yet). Token is used for this fetch only.
     *         After a default-branch push the repo's tool versions are read again (PROPOSED only).
     */
    private boolean refreshProjectMirror(GithubLinkedProject linkedProject, String deliveryId, boolean defaultBranchPush) {
        String repositoryAccessToken = githubAppInstallationTokenProvider.getRepositoryAccessToken(
                linkedProject.githubAppInstallationId(), linkedProject.githubRepoName());
        boolean mirrorWasFetched = repositoryMirrorService.refreshRepositoryMirror(
                linkedProject.sharedProjectId(), linkedProject.githubRepoFullName(), repositoryAccessToken);
        if (mirrorWasFetched) {
            auditService.recordAuditEvent(AuditEventType.REPOSITORY_MIRROR_REFRESHED, null,
                    linkedProject.sharedProjectId(),
                    linkedProject.githubRepoFullName() + " (delivery " + deliveryId + ")");
            if (defaultBranchPush) {
                projectToolchainProposalService.proposeToolchainsFromMirror(
                        linkedProject.sharedProjectId(), linkedProject.defaultBranchName());
                // .securedev/services.yaml: PROPOSED only, the owner confirms.
                projectServicesProposalService.proposeServicesFromMirror(
                        linkedProject.sharedProjectId(), linkedProject.defaultBranchName());
                // Feature T: the test section (or what the build files suggest): PROPOSED only.
                projectTestProposalService.proposeTestsFromMirror(
                        linkedProject.sharedProjectId(), linkedProject.defaultBranchName());
            }
            // Whichever refresh runs (coalesced ones included) publishes every pending update it brought in.
            publishDefaultBranchUpdatesNowInMirror(linkedProject.sharedProjectId());
        } else {
            defaultBranchUpdateTracker.forgetPendingUpdates(linkedProject.sharedProjectId());
        }
        return mirrorWasFetched;
    }

    /** Stores GitHub's default branch if it differs (audited PROJECT_DEFAULT_BRANCH_CHANGED). */
    private GithubLinkedProject adoptGithubDefaultBranch(GithubLinkedProject linkedProject, String githubDefaultBranchName) {
        if (githubDefaultBranchName == null || githubDefaultBranchName.equals(linkedProject.defaultBranchName())
                || !sharedProjectAppAccessService.changeDefaultBranch(linkedProject.sharedProjectId(), githubDefaultBranchName)) {
            return linkedProject;
        }
        return new GithubLinkedProject(linkedProject.companyId(), linkedProject.sharedProjectId(), linkedProject.githubRepoFullName(),
                linkedProject.githubRepoName(), linkedProject.githubAppInstallationId(), githubDefaultBranchName);
    }

    /** Valid ids only; a deleted branch (after = zeros) is not an update. */
    private void rememberDefaultBranchUpdate(GithubLinkedProject currentProject, GithubPushEventPayload githubPushEventPayload,
                                             String deliveryId) {
        String beforeCommitId = githubPushEventPayload.before();
        String afterCommitId = githubPushEventPayload.after();
        if (!GitCommitIds.isValid(beforeCommitId) || !GitCommitIds.isValid(afterCommitId)
                || GitCommitIds.isZero(afterCommitId)) {
            return;
        }
        defaultBranchUpdateTracker.rememberPendingUpdate(
                new DefaultBranchUpdatedEvent(currentProject.sharedProjectId(), beforeCommitId, afterCommitId, deliveryId,
                        currentProject.defaultBranchName()));
    }

    /** In a transaction, so AFTER_COMMIT listeners (notifications) run. */
    private void publishDefaultBranchUpdatesNowInMirror(Long sharedProjectId) {
        List<DefaultBranchUpdatedEvent> updatesInMirror = defaultBranchUpdateTracker.takeUpdatesNowInMirror(sharedProjectId);
        if (!updatesInMirror.isEmpty()) {
            newTransactionTemplate.executeWithoutResult(transactionStatus ->
                    updatesInMirror.forEach(applicationEventPublisher::publishEvent));
        }
    }

    private DeliveryOutcome handleInstallation(GithubInstallationEventPayload githubInstallationEventPayload) {
        String action = safeActionOf(githubInstallationEventPayload.action());
        Long installationId = installationIdOf(githubInstallationEventPayload.installation());
        if (installationId == null || action == null) {
            return DeliveryOutcome.ignored("missing installation or action", action, installationId, null);
        }
        if (isUnknownInstallation(installationId, "installation")) {
            return DeliveryOutcome.ignored(UNKNOWN_INSTALLATION, action, installationId, null);
        }
        int changedProjectCount = switch (action) {
            case "deleted" -> sharedProjectAppAccessService.disableProjectsForInstallation(
                    installationId, SharedProjectStatus.APP_ACCESS_REMOVED);
            case "suspend" -> sharedProjectAppAccessService.disableProjectsForInstallation(
                    installationId, SharedProjectStatus.APP_SUSPENDED);
            case "unsuspend" -> sharedProjectAppAccessService.enableProjectsForInstallation(installationId);
            default -> -1;
        };
        return toProjectStatusOutcome(changedProjectCount, action, installationId, null);
    }

    private DeliveryOutcome handleInstallationRepositories(
            GithubInstallationRepositoriesEventPayload githubInstallationRepositoriesEventPayload) {
        String action = safeActionOf(githubInstallationRepositoriesEventPayload.action());
        Long installationId = installationIdOf(githubInstallationRepositoriesEventPayload.installation());
        boolean removed = "removed".equals(action);
        if (installationId == null || !(removed || "added".equals(action))) {
            return DeliveryOutcome.ignored("action not handled", action, installationId, null);
        }
        if (isUnknownInstallation(installationId, "installation_repositories")) {
            return DeliveryOutcome.ignored(UNKNOWN_INSTALLATION, action, installationId, null);
        }
        // O4-B1: a repository given back to the App re-enables its project (only one the removal had disabled).
        List<GithubWebhookRepository> changedRepositories = Objects.requireNonNullElse(removed
                ? githubInstallationRepositoriesEventPayload.repositoriesRemoved()
                : githubInstallationRepositoriesEventPayload.repositoriesAdded(), List.of());
        int changedProjectCount = 0;
        String singleRepoFullName = null;
        for (GithubWebhookRepository changedRepository : changedRepositories) {
            String githubRepoFullName = safeRepoFullNameOf(changedRepository);
            if (githubRepoFullName != null && (removed
                    ? sharedProjectAppAccessService.disableProjectForRepository(installationId, githubRepoFullName)
                    : sharedProjectAppAccessService.enableProjectForRepository(installationId, githubRepoFullName))) {
                changedProjectCount++;
                singleRepoFullName = githubRepoFullName;
            }
        }
        return toProjectStatusOutcome(changedProjectCount, action, installationId,
                changedProjectCount == 1 ? singleRepoFullName : null);
    }

    /** -1 = action not handled; 0 = no SecureDev project affected. */
    private static DeliveryOutcome toProjectStatusOutcome(int changedProjectCount, String action,
                                                          Long installationId, String githubRepoFullName) {
        if (changedProjectCount < 0) {
            return DeliveryOutcome.ignored("action not handled", action, installationId, githubRepoFullName);
        }
        if (changedProjectCount == 0) {
            return DeliveryOutcome.ignored("no project status changed", action, installationId, githubRepoFullName);
        }
        return DeliveryOutcome.processed(changedProjectCount + " project(s) changed",
                action, installationId, githubRepoFullName);
    }

    private void finishDelivery(String deliveryId, DeliveryOutcome deliveryOutcome) {
        try {
            newTransactionTemplate.executeWithoutResult(transactionStatus ->
                    githubWebhookDeliveryRepository.findByDeliveryId(deliveryId).ifPresent(githubWebhookDelivery -> {
                        githubWebhookDelivery.describeTarget(deliveryOutcome.action(),
                                deliveryOutcome.installationId(), deliveryOutcome.githubRepoFullName());
                        githubWebhookDelivery.finish(deliveryOutcome.status(), deliveryOutcome.safeReason());
                    }));
        } catch (RuntimeException databaseException) {
            LOGGER.error("Could not record the outcome of webhook delivery {}: {}", deliveryId,
                    databaseException.getClass().getSimpleName());
        }
    }

    /** Fixed texts only: never exception messages (they can quote git output or payload text). */
    private static String toSafeFailureReason(RuntimeException processingFailure) {
        if (processingFailure instanceof GitAuthenticationFailedException) {
            return GitAuthenticationFailedException.SAFE_MESSAGE;
        }
        if (processingFailure instanceof RestClientException) {
            return "could not get a GitHub App token";
        }
        if (processingFailure instanceof IllegalStateException) {
            return "mirror refresh failed";
        }
        return "could not process the delivery";
    }

    /** Feature O4: an installation no company linked is rejected and recorded as a system audit. */
    private boolean isUnknownInstallation(Long installationId, String eventType) {
        if (sharedProjectAppAccessService.isKnownInstallation(installationId)) {
            return false;
        }
        auditService.recordSystemAuditEvent(AuditEventType.GITHUB_WEBHOOK_UNKNOWN_INSTALLATION,
                "installation #" + installationId + ", " + eventType);
        return true;
    }

    private static Long installationIdOf(GithubWebhookInstallation githubWebhookInstallation) {
        return githubWebhookInstallation == null ? null : githubWebhookInstallation.id();
    }

    private static String safeRepoFullNameOf(GithubWebhookRepository githubWebhookRepository) {
        String githubRepoFullName = githubWebhookRepository == null ? null : githubWebhookRepository.fullName();
        return githubRepoFullName != null && GITHUB_REPO_FULL_NAME_PATTERN.matcher(githubRepoFullName).matches()
                ? githubRepoFullName
                : null;
    }

    private static String safeActionOf(String action) {
        return action != null && GITHUB_WEBHOOK_ACTION_PATTERN.matcher(action).matches() ? action : null;
    }

    private record DeliveryOutcome(GithubWebhookDeliveryStatus status, String safeReason, String action,
                                   Long installationId, String githubRepoFullName) {

        static DeliveryOutcome processed(String safeReason, String action, Long installationId, String githubRepoFullName) {
            return new DeliveryOutcome(GithubWebhookDeliveryStatus.PROCESSED, safeReason, action, installationId,
                    githubRepoFullName);
        }

        static DeliveryOutcome ignored(String safeReason, String action, Long installationId, String githubRepoFullName) {
            return new DeliveryOutcome(GithubWebhookDeliveryStatus.IGNORED, safeReason, action, installationId,
                    githubRepoFullName);
        }

        static DeliveryOutcome failed(String safeReason) {
            return new DeliveryOutcome(GithubWebhookDeliveryStatus.FAILED, safeReason, null, null, null);
        }
    }
}
