package com.securedev.backend.toolchain.dto;

import java.time.Instant;

/**
 * @param installState QUEUED / INSTALLING / READY / FAILED for this server's CPU architecture,
 *                     or NOT_INSTALLED if no install was ever requested
 */
public record ConfirmedToolchainResponse(String tool, String requestedVersion, String exactVersion,
                                         String installState, Long confirmedByUserAccountId, Instant confirmedAt) {
}
