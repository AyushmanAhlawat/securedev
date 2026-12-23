package com.securedev.backend.editor;

import com.securedev.backend.company.TenantRepository;

import java.util.Optional;

public interface WorkspaceViewStateRepository extends TenantRepository<WorkspaceViewState, Long> {

    Optional<WorkspaceViewState> findByCompanyIdAndWorkspaceIdAndUserAccountId(Long companyId, String workspaceId,
                                                                                Long userAccountId);
}
