package com.securedev.backend.githubwebhook;

/**
 * The project's default branch moved on GitHub, AND the mirror already contains afterSha. Published once per
 * delivery; listeners (notifications) must still de-duplicate per (project, afterSha).
 *
 * @param beforeSha 40 hex; all zeros if the branch was just created
 * @param afterSha  40 hex, never all zeros (deletions publish nothing)
 * @param defaultBranchName the project's default branch at the time of the push (validated name)
 */
public record DefaultBranchUpdatedEvent(Long sharedProjectId, String beforeSha, String afterSha, String deliveryId,
                                        String defaultBranchName) {
}
