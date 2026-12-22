package com.securedev.backend.packages;

import com.securedev.backend.packages.dto.PackageRequestResponse;

import java.util.List;

/** The owner's view of what each workspace downloaded through the package gateway (last 30 days). */
public interface PackageRequestService {

    /**
     * Newest first, at most 500 rows.
     *
     * @throws org.springframework.web.server.ResponseStatusException 404 for non-members (hides the project),
     *         403 for members
     */
    List<PackageRequestResponse> listProjectPackageRequests(Long actingUserAccountId, Long sharedProjectId);
}
