package com.securedev.backend.packages;

/**
 * Turns the gateway's access log into per-workspace package download counts (owner view), every minute.
 * Each workspace has its own network, so a request's source address identifies the workspace.
 */
public interface PackageRequestLogImporter {

    /**
     * Rotates the gateway's access log (nginx reopens a fresh one), counts successful package downloads per
     * workspace, adds them to the database and deletes the rotated file. Requests from unknown addresses and
     * lines that are not downloads are skipped. Never throws: failures are logged without paths.
     *
     * @return how many download requests were counted
     */
    int importGatewayAccessLog();

    /**
     * Deletes rows not seen for longer than securedev.packages.request-log-retention.
     *
     * @return how many were deleted
     */
    int deleteExpiredPackageRequests();
}
