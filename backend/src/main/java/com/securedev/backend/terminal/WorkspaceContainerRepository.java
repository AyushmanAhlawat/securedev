package com.securedev.backend.terminal;

import com.securedev.backend.company.AllCompanies;
import com.securedev.backend.company.TenantRepository;

import java.util.List;
import java.util.Optional;

/** Database access for WorkspaceContainer. Used only inside the terminal package. */
public interface WorkspaceContainerRepository extends TenantRepository<WorkspaceContainer, String> {

    Optional<WorkspaceContainer> findByCompanyIdAndWorkspaceId(Long companyId, String workspaceId);

    @AllCompanies("idle reaper, start-up reconciliation and orphan clean-up over every container")
    List<WorkspaceContainer> findAllByState(WorkspaceContainerState state);

    @AllCompanies("start-up reconciliation: rows whose container may have been removed outside SecureDev")
    List<WorkspaceContainer> findAllByContainerIdIsNotNull();

    List<WorkspaceContainer> findAllByCompanyIdAndSharedProjectId(Long companyId, Long sharedProjectId);
}
