package com.securedev.backend.alert;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.alert.AlertResponses.AlertPageResponse;
import com.securedev.backend.alert.AlertResponses.AlertResponse;
import com.securedev.backend.alert.AlertResponses.UnreadAlertCountResponse;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.project.ProjectMemberRepository;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import com.securedev.backend.user.UserAccountStatus;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class AlertServiceImpl implements AlertService {

    /** System alerts: securedev.alerts.retention (default 90 days). */
    private final Duration retention;
    static final int DEFAULT_PAGE = 30;
    static final int MAX_PAGE = 50;

    private final AlertRepository alertRepository;
    private final UserAccountRepository userAccountRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final PermissionService permissionService;
    private final CurrentUserProvider currentUserProvider;
    private final CompanyContext companyContext;
    private final TransactionTemplate ownTransaction;
    private final Clock clock;

    public AlertServiceImpl(AlertRepository alertRepository, UserAccountRepository userAccountRepository,
                            ProjectMemberRepository projectMemberRepository, PermissionService permissionService,
                            CurrentUserProvider currentUserProvider, CompanyContext companyContext,
                            PlatformTransactionManager transactionManager,
                            @org.springframework.beans.factory.annotation.Value("${securedev.alerts.retention:90d}")
                            Duration retention) {
        this.retention = retention;
        this.alertRepository = alertRepository;
        this.userAccountRepository = userAccountRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.permissionService = permissionService;
        this.currentUserProvider = currentUserProvider;
        this.companyContext = companyContext;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = Clock.systemUTC();
    }

    @Override
    public void raise(Long companyId, AlertType alertType, Collection<Long> recipientUserAccountIds,
                      Long sharedProjectId, String title, String body, String linkRoute) {
        if (companyId == null || recipientUserAccountIds == null || recipientUserAccountIds.isEmpty()) {
            return;
        }
        Set<Long> recipients = new LinkedHashSet<>(recipientUserAccountIds);
        companyContext.runAs(companyId, () -> ownTransaction.executeWithoutResult(status -> {
            Instant now = clock.instant();
            for (Long recipient : recipients) {
                boolean inCompany = recipient != null && userAccountRepository
                        .findByCompanyIdAndUserAccountId(companyId, recipient)
                        .filter(user -> user.getUserStatus() != UserAccountStatus.REMOVED).isPresent();
                if (inCompany) {
                    alertRepository.save(new Alert(companyId, recipient, alertType, title, body, linkRoute,
                            sharedProjectId, now));
                }
            }
        }));
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> holdersOf(Long companyId, Permission... anyOf) {
        List<Permission> wanted = Arrays.asList(anyOf);
        return userAccountRepository.findAllByCompanyIdOrderByUserAccountIdAsc(companyId).stream()
                .filter(user -> user.getUserStatus() != UserAccountStatus.REMOVED)
                .filter(user -> permissionService.permissionsOf(user).stream().anyMatch(wanted::contains))
                .map(UserAccount::getUserAccountId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    @Override
    public Set<Long> projectHoldersOf(Long companyId, Long sharedProjectId, Permission permission) {
        return companyContext.callAs(companyId, () -> userAccountRepository
                .findAllByCompanyIdOrderByUserAccountIdAsc(companyId).stream()
                .filter(user -> user.getUserStatus() != UserAccountStatus.REMOVED)
                .filter(user -> permissionService.hasProjectPermission(user.getUserAccountId(), sharedProjectId,
                        permission))
                .map(UserAccount::getUserAccountId)
                .collect(Collectors.toCollection(LinkedHashSet::new)));
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> projectMembersOf(Long companyId, Long sharedProjectId) {
        return projectMemberRepository.findAllMembersOfProject(companyId, sharedProjectId).stream()
                .map(member -> member.getMemberUserAccount().getUserAccountId())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    @Override
    @Transactional(readOnly = true)
    public AlertPageResponse listMine(Long beforeId, Integer limit, boolean unreadOnly, Set<AlertSeverity> severities) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        int pageSize = limit == null ? DEFAULT_PAGE : Math.max(1, Math.min(limit, MAX_PAGE));
        Set<AlertSeverity> wanted = severities == null || severities.isEmpty() ? EnumSet.allOf(AlertSeverity.class) : severities;
        List<Alert> page = alertRepository.findPage(me.getCompanyId(), me.getUserAccountId(), beforeId, unreadOnly,
                wanted, PageRequest.of(0, pageSize + 1));
        boolean more = page.size() > pageSize;
        List<Alert> items = more ? page.subList(0, pageSize) : page;
        return new AlertPageResponse(items.stream().map(AlertResponse::from).toList(),
                more ? items.getLast().getAlertId() : null);
    }

    @Override
    @Transactional(readOnly = true)
    public UnreadAlertCountResponse unreadCountMine() {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        return new UnreadAlertCountResponse(alertRepository.countByCompanyIdAndRecipientUserAccountIdAndReadAtIsNull(
                me.getCompanyId(), me.getUserAccountId()));
    }

    @Override
    @Transactional
    public UnreadAlertCountResponse markRead(Long alertId) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        alertRepository.findByCompanyIdAndRecipientUserAccountIdAndAlertId(me.getCompanyId(), me.getUserAccountId(), alertId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Alert not found"))
                .markRead(clock.instant());
        alertRepository.flush();
        return unreadCountMine();
    }

    @Override
    @Transactional
    public UnreadAlertCountResponse markAllRead() {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        alertRepository.markAllRead(me.getCompanyId(), me.getUserAccountId(), clock.instant());
        return new UnreadAlertCountResponse(0);
    }

    @Override
    @Transactional
    public int deleteExpired() {
        return alertRepository.deleteCreatedBefore(clock.instant().minus(retention));
    }
}
