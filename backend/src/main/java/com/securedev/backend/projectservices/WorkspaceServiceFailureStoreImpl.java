package com.securedev.backend.projectservices;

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
    private final Clock clock = Clock.systemUTC();

    public WorkspaceServiceFailureStoreImpl(WorkspaceServiceFailureRepository workspaceServiceFailureRepository,
                                            CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.workspaceServiceFailureRepository = workspaceServiceFailureRepository;
    }

    @Override
    @Transactional
    public void recordFailure(String workspaceId, String serviceAlias, String safeReason) {
        WorkspaceServiceFailure failure = workspaceServiceFailureRepository
                .findByCompanyIdAndWorkspaceIdAndServiceAlias(companyContext.requireCompanyId(), workspaceId, serviceAlias)
                .orElseGet(() -> new WorkspaceServiceFailure(companyContext.requireCompanyId(), workspaceId, serviceAlias, safeReason, clock.instant()));
        failure.update(safeReason, clock.instant());
        workspaceServiceFailureRepository.save(failure);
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
