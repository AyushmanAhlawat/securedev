package com.securedev.backend.alert;

import com.securedev.backend.access.Permission;
import com.securedev.backend.audit.AuditRecordedEvent;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.project.SharedProjectStatus;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Home dashboard: turns audited events into alerts for the people who should know (after the audit's commit).
 * Recipients: the member it is about, or the holders of a permission (never the person who did it).
 */
@Component
public class AuditAlertRouter {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuditAlertRouter.class);

    private final AlertService alertService;
    private final UserAccountRepository userAccountRepository;
    private final SharedProjectRepository sharedProjectRepository;

    public AuditAlertRouter(AlertService alertService, UserAccountRepository userAccountRepository,
                            SharedProjectRepository sharedProjectRepository) {
        this.alertService = alertService;
        this.userAccountRepository = userAccountRepository;
        this.sharedProjectRepository = sharedProjectRepository;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onAuditRecorded(AuditRecordedEvent event) {
        if (event.companyId() == null) {
            return;
        }
        try {
            route(event);
        } catch (RuntimeException routingFailure) {
            // An alert is a convenience: never fails the action that was audited.
            LOGGER.warn("Alert for {} not raised ({})", event.auditEventType(), routingFailure.getClass().getSimpleName());
        }
    }

    private void route(AuditRecordedEvent event) {
        Long companyId = event.companyId();
        Long projectId = event.sharedProjectId();
        switch (event.auditEventType()) {
            case LOGIN_SUCCEEDED, USER_SIGNED_IN -> toSelf(event, AlertType.SESSION_NEW, "New sign-in to your account",
                    "If this wasn't you, change your password and sign out your other sessions.", null);
            case PASSWORD_RESET -> toSelf(event, AlertType.PASSWORD_CHANGED, "Your password was changed",
                    "Every session was signed out. If this wasn't you, tell your company's owner.", null);
            case PASSWORD_CHANGED -> toSelf(event, AlertType.PASSWORD_CHANGED, "Your password was changed",
                    "Your other sessions were signed out. If this wasn't you, tell your company's owner.", null);
            case GITHUB_IDENTITY_UNLINKED -> toSelf(event, AlertType.GITHUB_IDENTITY_UNLINKED,
                    "Your GitHub account was unlinked", "If this wasn't you, change your password and sign out your other sessions.",
                    AlertLinks.PROFILE);
            case MEMBER_ROLE_CHANGED -> toSubject(event, AlertType.ACCESS_CHANGED,
                    "Your role is now " + afterArrow(event.auditTargetDescription()),
                    "What you can do in SecureDev changed.", AlertLinks.HOME);
            case PROJECT_MEMBER_INVITED -> toSubject(event, AlertType.ACCESS_CHANGED,
                    "You now have access to " + projectName(companyId, projectId),
                    "Open it from Home.", AlertLinks.project(projectId));
            case PROJECT_MEMBER_FOLDER_CHANGED -> toSubject(event, AlertType.ACCESS_CHANGED,
                    "Your access to " + projectName(companyId, projectId) + " changed", null, AlertLinks.project(projectId));
            case PROJECT_MEMBER_REMOVED -> toSubject(event, AlertType.ACCESS_CHANGED,
                    "Your access to " + projectName(companyId, projectId) + " was removed", null, AlertLinks.HOME);
            case WORKSPACE_SETUP_FAILED -> toSubject(event, AlertType.SETUP_FAILED,
                    "Setup failed in your " + projectName(companyId, projectId) + " workspace",
                    "Open the workspace to see the setup log.", AlertLinks.workspace(projectId));
            // The runner is also the actor (their own activity), and still wants to know: they may have left the page.
            case TEST_RUN_FAILED -> raise(event, AlertType.TEST_FAILED,
                    "Tests failed in your " + projectName(companyId, projectId) + " workspace",
                    "Open the workspace's Tests tab to see the log.", AlertLinks.workspace(projectId),
                    event.subjectUserAccountId() == null ? Set.of() : Set.of(event.subjectUserAccountId()));
            case TEST_GATE_BYPASSED -> raise(event, AlertType.TEST_GATE_BYPASSED,
                    "Tests were skipped for code leaving " + projectName(companyId, projectId), event.auditTargetDescription(),
                    AlertLinks.projectSection(projectId, AlertLinks.TESTS_SECTION),
                    without(alertService.projectHoldersOf(companyId, projectId, Permission.PROJECT_SETTINGS_MANAGE), event));
            case INVITE_ACCEPTED -> toHolders(event, AlertType.INVITE_ACCEPTED,
                    nameOf(companyId, event.actorUserAccountId()) + " accepted their invite", null, AlertLinks.MEMBERS,
                    Permission.MEMBERS_MANAGE, Permission.MEMBERS_INVITE);
            case MEMBER_REMOVED -> toHolders(event, AlertType.MEMBER_REMOVED,
                    nameOf(companyId, event.subjectUserAccountId()) + " was removed from the company", null,
                    AlertLinks.MEMBERS, Permission.MEMBERS_MANAGE, Permission.MEMBERS_INVITE);
            case ACCOUNT_LOCKED -> toHolders(event, AlertType.SECURITY_ACCOUNT_LOCKED,
                    nameOf(companyId, event.actorUserAccountId()) + "'s account was locked after repeated failed sign-ins",
                    "It unlocks after 15 minutes.", AlertLinks.SECURITY, Permission.AUDIT_VIEW);
            case BACKUP_EMAIL_CODE_USED -> toHolders(event, AlertType.SECURITY_BACKUP_CODE_USED,
                    nameOf(companyId, event.actorUserAccountId()) + " signed in with a backup email code", null,
                    AlertLinks.SECURITY, Permission.AUDIT_VIEW);
            case ANTI_LEAK_SETTINGS_CHANGED -> raise(event, AlertType.ANTI_LEAK_SETTINGS_CHANGED,
                    "Anti-leak settings of " + projectName(companyId, projectId) + " changed", event.auditTargetDescription(),
                    AlertLinks.projectSection(projectId, AlertLinks.ANTI_LEAK_SECTION),
                    without(alertService.projectMembersOf(companyId, projectId), event));
            case BULK_READ_SUSPECTED -> raise(event, AlertType.SECURITY_BULK_READ,
                    "Possible bulk reading in " + projectName(companyId, projectId),
                    "Many files were opened quickly. Check the project's audit log.", AlertLinks.project(projectId),
                    without(alertService.projectHoldersOf(companyId, projectId, Permission.AUDIT_VIEW), event));
            case PROJECT_DISABLED -> {
                String target = event.auditTargetDescription() == null ? "" : event.auditTargetDescription();
                AlertType type = target.contains(": " + SharedProjectStatus.APP_ACCESS_REMOVED) ? AlertType.GITHUB_ACCESS_REMOVED
                        : target.contains(": " + SharedProjectStatus.APP_SUSPENDED) ? AlertType.INSTALLATION_SUSPENDED
                        : AlertType.PROJECT_DISABLED;
                toHolders(event, type, githubTitle(type, projectName(companyId, projectId)),
                        "Its members can't open it until GitHub access is back.", AlertLinks.GITHUB,
                        Permission.GITHUB_MANAGE, Permission.PROJECTS_MANAGE);
            }
            case PROJECT_ENABLED -> toHolders(event, AlertType.PROJECT_ENABLED,
                    projectName(companyId, projectId) + " can be used again", null, AlertLinks.project(projectId),
                    Permission.GITHUB_MANAGE, Permission.PROJECTS_MANAGE);
            default -> { }
        }
    }

    private static String githubTitle(AlertType type, String project) {
        return switch (type) {
            case GITHUB_ACCESS_REMOVED -> "GitHub access to " + project + " was removed";
            case INSTALLATION_SUSPENDED -> "The GitHub App was suspended for " + project;
            default -> project + " was disabled";
        };
    }

    private void toSelf(AuditRecordedEvent event, AlertType type, String title, String body, String link) {
        raise(event, type, title, body, link, event.actorUserAccountId() == null ? Set.of() : Set.of(event.actorUserAccountId()));
    }

    private void toSubject(AuditRecordedEvent event, AlertType type, String title, String body, String link) {
        Long subject = event.subjectUserAccountId();
        if (subject != null && !subject.equals(event.actorUserAccountId())) {
            raise(event, type, title, body, link, Set.of(subject));
        }
    }

    private void toHolders(AuditRecordedEvent event, AlertType type, String title, String body, String link,
                           Permission... anyOf) {
        raise(event, type, title, body, link, without(alertService.holdersOf(event.companyId(), anyOf), event));
    }

    private void raise(AuditRecordedEvent event, AlertType type, String title, String body, String link,
                       Set<Long> recipients) {
        alertService.raise(event.companyId(), type, recipients, event.sharedProjectId(), title, body, link);
    }

    /** Never the person who did it, nor the member it is about (they get their own alert, or are gone). */
    private static Set<Long> without(Set<Long> recipients, AuditRecordedEvent event) {
        Set<Long> remaining = new LinkedHashSet<>(recipients);
        remaining.remove(event.actorUserAccountId());
        remaining.remove(event.subjectUserAccountId());
        return remaining;
    }

    private String projectName(Long companyId, Long projectId) {
        return projectId == null ? "a project" : sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, projectId)
                .map(SharedProject::getGithubRepoFullName).orElse("a project");
    }

    private String nameOf(Long companyId, Long userAccountId) {
        return userAccountId == null ? "Someone" : userAccountRepository.findByCompanyIdAndUserAccountId(companyId, userAccountId)
                .map(AuditAlertRouter::displayName).orElse("Someone");
    }

    static String displayName(UserAccount user) {
        return user.getDisplayName() != null ? user.getDisplayName()
                : user.getGithubLogin() != null ? user.getGithubLogin() : "A teammate";
    }

    /** "user #5: Developer -> Team lead" → "Team lead" (the audit's own fixed format). */
    private static String afterArrow(String target) {
        int arrow = target == null ? -1 : target.lastIndexOf("-> ");
        return arrow < 0 ? "different" : target.substring(arrow + 3);
    }
}
