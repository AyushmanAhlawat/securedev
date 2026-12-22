package com.securedev.backend.packages;

import com.securedev.backend.packages.dto.PackageRequestResponse;
import com.securedev.backend.user.CurrentUserProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Owner only: which packages each workspace downloaded through the gateway. */
@RestController
public class PackageRequestController {

    private final PackageRequestService packageRequestService;
    private final CurrentUserProvider currentUserProvider;

    public PackageRequestController(PackageRequestService packageRequestService, CurrentUserProvider currentUserProvider) {
        this.packageRequestService = packageRequestService;
        this.currentUserProvider = currentUserProvider;
    }

    /** GET /api/v1/projects/{id}/package-requests → newest first. */
    @GetMapping("/api/v1/projects/{sharedProjectId}/package-requests")
    public ResponseEntity<List<PackageRequestResponse>> listProjectPackageRequests(@PathVariable Long sharedProjectId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(packageRequestService
                .listProjectPackageRequests(currentUserProvider.getCurrentUserAccountId(), sharedProjectId));
    }
}
