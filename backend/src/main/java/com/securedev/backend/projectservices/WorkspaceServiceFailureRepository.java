package com.securedev.backend.projectservices;

import com.securedev.backend.company.TenantRepository;

import java.util.List;
import java.util.Optional;

/** Feature C2: the last start failure per service of a workspace. Used only by WorkspaceServiceFailureStoreImpl. */
public interface WorkspaceServiceFailureRepository extends TenantRepository<WorkspaceServiceFailure, Long> {

    List<WorkspaceServiceFailure> findAllByCompanyIdAndWorkspaceId(Long companyId, String workspaceId);

    Optional<WorkspaceServiceFailure> findByCompanyIdAndWorkspaceIdAndServiceAlias(Long companyId, String workspaceId,
                                                                                  String serviceAlias);

    long deleteByCompanyIdAndWorkspaceIdAndServiceAlias(Long companyId, String workspaceId, String serviceAlias);

    long deleteAllByCompanyIdAndWorkspaceId(Long companyId, String workspaceId);
}
