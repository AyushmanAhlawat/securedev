package com.securedev.backend.antileak;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.antileak.dto.ProjectAntiLeakSettingsResponse;
import com.securedev.backend.antileak.dto.WorkspaceAntiLeakPolicyResponse;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Service
public class WorkspaceAntiLeakPolicyServiceImpl implements WorkspaceAntiLeakPolicyService {

    private static final String WATERMARK_SEPARATOR = " · ";

    private final WorkspaceService workspaceService;
    private final ProjectAntiLeakSettingsService projectAntiLeakSettingsService;
    private final UserAccountService userAccountService;
    private final Clock clock;
    private final CompanyContext companyContext;

    @Autowired
    public WorkspaceAntiLeakPolicyServiceImpl(WorkspaceService workspaceService,
                                              ProjectAntiLeakSettingsService projectAntiLeakSettingsService,
                                              UserAccountService userAccountService,
                                              CompanyContext companyContext) {
        this(workspaceService, projectAntiLeakSettingsService, userAccountService, Clock.systemUTC(), companyContext);
    }

    /** For tests: a fixed clock. */
    WorkspaceAntiLeakPolicyServiceImpl(WorkspaceService workspaceService,
                                       ProjectAntiLeakSettingsService projectAntiLeakSettingsService,
                                       UserAccountService userAccountService, Clock clock,
                                       CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.workspaceService = workspaceService;
        this.projectAntiLeakSettingsService = projectAntiLeakSettingsService;
        this.userAccountService = userAccountService;
        this.clock = clock;
    }

    @Override
    public WorkspaceAntiLeakPolicyResponse getWorkspaceAntiLeakPolicy(Long actingUserAccountId, String workspaceId) {
        WorkspaceAccessContext workspaceAccessContext =
                workspaceService.requireWorkspaceAccess(actingUserAccountId, workspaceId);
        ProjectAntiLeakSettingsResponse projectAntiLeakSettings = projectAntiLeakSettingsService
                .getEffectiveProjectAntiLeakSettings(workspaceAccessContext.projectAccessGrant().sharedProjectId());
        String watermarkText = projectAntiLeakSettings.watermarkEnabled()
                ? buildWatermarkText(actingUserAccountId)
                : null;
        return new WorkspaceAntiLeakPolicyResponse(projectAntiLeakSettings.copyLineLimit(),
                projectAntiLeakSettings.watermarkEnabled(), watermarkText);
    }

    /**
     * GitHub login (else the account's name, BS-B1: password accounts have no login) + server time (decision 5):
     * identifies who leaked a screenshot.
     */
    private String buildWatermarkText(Long actingUserAccountId) {
        UserAccount userAccount = userAccountService.getUserAccountById(companyContext.requireCompanyId(), actingUserAccountId);
        String name = userAccount.getGithubLogin() != null ? userAccount.getGithubLogin()
                : userAccount.getDisplayName() != null ? userAccount.getDisplayName() : "#" + userAccount.getUserAccountId();
        Instant serverTime = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        return name + WATERMARK_SEPARATOR + serverTime;
    }
}
