package com.securedev.backend.alert;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.preview.ProjectPreviewSettingChangedEvent;
import com.securedev.backend.project.SharedProject;
import com.securedev.backend.project.SharedProjectRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Home dashboard: app preview switched on or off → the project's members are told (switched off: their open previews
 * were closed).
 */
@Component
public class PreviewSettingAlertListener {

    private final AlertService alertService;
    private final SharedProjectRepository sharedProjectRepository;
    private final CompanyContext companyContext;

    public PreviewSettingAlertListener(AlertService alertService, SharedProjectRepository sharedProjectRepository,
                                        CompanyContext companyContext) {
        this.alertService = alertService;
        this.sharedProjectRepository = sharedProjectRepository;
        this.companyContext = companyContext;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onPreviewSettingChanged(ProjectPreviewSettingChangedEvent event) {
        Long companyId = companyContext.requireCompanyId();
        String project = sharedProjectRepository.findByCompanyIdAndSharedProjectId(companyId, event.sharedProjectId())
                .map(SharedProject::getGithubRepoFullName).orElse("a project");
        alertService.raise(companyId, event.previewEnabled() ? AlertType.PREVIEW_ENABLED : AlertType.PREVIEW_DISABLED,
                alertService.projectMembersOf(companyId, event.sharedProjectId()), event.sharedProjectId(),
                "App preview was turned " + (event.previewEnabled() ? "on" : "off") + " for " + project, null,
                AlertLinks.projectSection(event.sharedProjectId(), AlertLinks.ANTI_LEAK_SECTION));
    }
}
