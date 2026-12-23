package com.securedev.backend.projectservices;

import com.securedev.backend.alert.AlertType;
import com.securedev.backend.alert.AlertService;
import com.securedev.backend.workspace.WorkspaceService;
import com.securedev.backend.company.CompanyContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Map;
import java.util.TreeMap;

@Component
public class WorkspaceServiceFailureStoreImpl implements WorkspaceServiceFailureStore {

    private final WorkspaceServiceFailureRepository workspaceServiceFailureRepository;
    private final CompanyContext companyContext;
    private final WorkspaceService workspaceService;
    private final AlertService alertService;
    private final Clock clock = Clock.systemUTC();

    public WorkspaceServiceFailureStoreImpl(WorkspaceServiceFailureRepository workspaceServiceFailureRepository,
                                            CompanyContext companyContext,
                                            WorkspaceService workspaceService,
                                            AlertService alertService) {
        this.alertService = alertService;
        this.workspaceService = workspaceService;
        this.companyContext = companyContext;
        this.workspaceServiceFailureRepository = workspaceServiceFailureRepository;
    }

    @Override
    @Transactional
    public void recordFailure(String workspaceId, String serviceAlias, String safeReason) {
        java.util.Optional<WorkspaceServiceFailure> known = workspaceServiceFailureRepository
                .findByCompanyIdAndWorkspaceIdAndServiceAlias(companyContext.requireCompanyId(), workspaceId, serviceAlias);
        WorkspaceServiceFailure failure = known
                .orElseGet(() -> new WorkspaceServiceFailure(companyContext.requireCompanyId(), workspaceId, serviceAlias, safeReason, clock.instant()));
        failure.update(safeReason, clock.instant());
        workspaceServiceFailureRepository.save(failure);
        if (known.isEmpty()) {
            // Home alert for the workspace's member, once per failing service (repeats only update the reason).
            workspaceService.findWorkspaceOwnership(workspaceId).ifPresent(ownership -> alertService.raise(
                    companyContext.requireCompanyId(), AlertType.SERVICE_FAILED, java.util.List.of(ownership.userAccountId()),
                    ownership.sharedProjectId(), "Service \"" + serviceAlias + "\" failed in your workspace",
                    "Open the workspace to see why.", "/workspace/" + ownership.sharedProjectId()));
        }
    }

    @Override
    @Transactional
    public void clearFailure(String workspaceId, String serviceAlias) {
        workspaceServiceFailureRepository.deleteByCompanyIdAndWorkspaceIdAndServiceAlias(companyContext.requireCompanyId(), workspaceId, serviceAlias);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, String> failureReasons(String workspaceId) {
        Map<String, String> reasons = new TreeMap<>();
        workspaceServiceFailureRepository.findAllByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId)
                .forEach(failure -> reasons.put(failure.getServiceAlias(), failure.getReason()));
        return reasons;
    }

    @Override
    @Transactional
    public void clearWorkspace(String workspaceId) {
        workspaceServiceFailureRepository.deleteAllByCompanyIdAndWorkspaceId(companyContext.requireCompanyId(), workspaceId);
    }
}
