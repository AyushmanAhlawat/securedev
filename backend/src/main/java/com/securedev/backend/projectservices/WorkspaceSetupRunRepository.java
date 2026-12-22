package com.securedev.backend.projectservices;

import com.securedev.backend.company.AllCompanies;
import com.securedev.backend.company.TenantRepository;

import java.util.List;
import java.util.Optional;

/** Database access for WorkspaceSetupRun. Used only inside the projectservices module. */
public interface WorkspaceSetupRunRepository extends TenantRepository<WorkspaceSetupRun, Long> {

    Optional<WorkspaceSetupRun> findByCompanyIdAndWorkspaceSetupRunId(Long companyId, Long workspaceSetupRunId);

    Optional<WorkspaceSetupRun> findByCompanyIdAndWorkspaceId(Long companyId, String workspaceId);

    @AllCompanies("start-up recovery: setup runs left RUNNING by a stopped server")
    List<WorkspaceSetupRun> findAllByRunState(WorkspaceSetupState runState);
}
