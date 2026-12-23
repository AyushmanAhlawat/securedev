package com.securedev.backend.notification;

import com.securedev.backend.alert.AlertType;
import com.securedev.backend.alert.AlertService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.config.NotificationAsyncConfig;
import com.securedev.backend.git.GitChangedPathNames;
import com.securedev.backend.git.RepositoryMirrorService;
import com.securedev.backend.githubwebhook.DefaultBranchUpdatedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

@Service
public class DefaultBranchUpdateNotifierImpl implements DefaultBranchUpdateNotifier {

    private static final Logger LOGGER = LoggerFactory.getLogger(DefaultBranchUpdateNotifierImpl.class);

    private final ProjectNotificationRepository projectNotificationRepository;
    private final ProjectNotificationChangedPathRepository projectNotificationChangedPathRepository;
    private final RepositoryMirrorService repositoryMirrorService;
    private final TaskExecutor notificationExecutor;
    private final TransactionTemplate ownTransactionTemplate;
    private final CompanyContext companyContext;
    private final AlertService alertService;

    public DefaultBranchUpdateNotifierImpl(ProjectNotificationRepository projectNotificationRepository,
                                           ProjectNotificationChangedPathRepository projectNotificationChangedPathRepository,
                                           RepositoryMirrorService repositoryMirrorService,
                                           @Qualifier(NotificationAsyncConfig.NOTIFICATION_EXECUTOR)
                                           TaskExecutor notificationExecutor,
                                           PlatformTransactionManager platformTransactionManager,
                                           CompanyContext companyContext,
                                           AlertService alertService) {
        this.alertService = alertService;
        this.companyContext = companyContext;
        this.projectNotificationRepository = projectNotificationRepository;
        this.projectNotificationChangedPathRepository = projectNotificationChangedPathRepository;
        this.repositoryMirrorService = repositoryMirrorService;
        this.notificationExecutor = notificationExecutor;
        this.ownTransactionTemplate = new TransactionTemplate(platformTransactionManager);
        this.ownTransactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** After the webhook worker's transaction commits; the git work runs on the small notification pool. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onDefaultBranchUpdated(DefaultBranchUpdatedEvent defaultBranchUpdatedEvent) {
        try {
            notificationExecutor.execute(() -> notifyDefaultBranchUpdated(defaultBranchUpdatedEvent));
        } catch (TaskRejectedException queueFull) {
            LOGGER.warn("Project {}: notification for delivery {} skipped (queue full)",
                    defaultBranchUpdatedEvent.sharedProjectId(), defaultBranchUpdatedEvent.deliveryId());
        }
    }

    @Override
    public boolean notifyDefaultBranchUpdated(DefaultBranchUpdatedEvent defaultBranchUpdatedEvent) {
        Long sharedProjectId = defaultBranchUpdatedEvent.sharedProjectId();
        String newCommitId = defaultBranchUpdatedEvent.afterSha();
        if (projectNotificationRepository.existsByCompanyIdAndSharedProjectIdAndNotificationTypeAndNewCommitId(companyContext.requireCompanyId(), 
                sharedProjectId, ProjectNotificationType.MAIN_UPDATED, newCommitId)) {
            return false;
        }
        DefaultBranchChange defaultBranchChange = readDefaultBranchChange(defaultBranchUpdatedEvent);
        ProjectNotification projectNotification = ProjectNotification.defaultBranchUpdated(companyContext.requireCompanyId(), sharedProjectId,
                titleOf(defaultBranchUpdatedEvent.defaultBranchName(), defaultBranchChange.commitCount()), newCommitId,
                defaultBranchChange.commitCount(), defaultBranchChange.totalChangedFiles());
        try {
            ownTransactionTemplate.executeWithoutResult(transactionStatus -> {
                Long projectNotificationId = projectNotificationRepository.saveAndFlush(projectNotification)
                        .getProjectNotificationId();
                projectNotificationChangedPathRepository.saveAll(defaultBranchChange.changedPaths().stream()
                        .filter(changedPath -> changedPath.length() <= ProjectNotificationChangedPath.MAX_PATH_LENGTH)
                        .map(changedPath -> new ProjectNotificationChangedPath(companyContext.requireCompanyId(), projectNotificationId, changedPath))
                        .toList());
            });
            alertService.raise(companyContext.requireCompanyId(), AlertType.DEFAULT_BRANCH_UPDATED,
                    alertService.projectMembersOf(companyContext.requireCompanyId(), sharedProjectId), sharedProjectId,
                    projectNotification.getTitle(), "Update your workspace from Home or the workspace.",
                    "/workspace/" + sharedProjectId);
            return true;
        } catch (DataIntegrityViolationException alreadyNotified) {
            return false; // the same commit was stored meanwhile (unique key)
        }
    }

    /** Counts from the mirror; on a git failure the counts are unknown (null) rather than the push being lost. */
    private DefaultBranchChange readDefaultBranchChange(DefaultBranchUpdatedEvent defaultBranchUpdatedEvent) {
        try {
            int commitCount = repositoryMirrorService.countCommitsBetween(defaultBranchUpdatedEvent.sharedProjectId(),
                    defaultBranchUpdatedEvent.beforeSha(), defaultBranchUpdatedEvent.afterSha());
            GitChangedPathNames changedPaths = repositoryMirrorService.listChangedPathsBetween(
                    defaultBranchUpdatedEvent.sharedProjectId(), defaultBranchUpdatedEvent.beforeSha(),
                    defaultBranchUpdatedEvent.afterSha());
            return new DefaultBranchChange(commitCount, changedPaths.paths().size(), changedPaths.paths());
        } catch (IllegalStateException | IllegalArgumentException gitFailure) {
            LOGGER.warn("Project {}: counts for delivery {} unknown ({})", defaultBranchUpdatedEvent.sharedProjectId(),
                    defaultBranchUpdatedEvent.deliveryId(), gitFailure.getClass().getSimpleName());
            return new DefaultBranchChange(null, null, List.of());
        }
    }

    /** "main was updated: 3 new commits". No commit messages, authors or file names. */
    static String titleOf(String defaultBranchName, Integer commitCount) {
        String title = commitCount == null
                ? defaultBranchName + " was updated"
                : defaultBranchName + " was updated: " + commitCount + " new commit" + (commitCount == 1 ? "" : "s");
        return title.length() <= ProjectNotification.MAX_TITLE_LENGTH
                ? title
                : title.substring(0, ProjectNotification.MAX_TITLE_LENGTH);
    }

    /** changedPaths: SERVER USE ONLY. */
    private record DefaultBranchChange(Integer commitCount, Integer totalChangedFiles, List<String> changedPaths) {
    }
}
