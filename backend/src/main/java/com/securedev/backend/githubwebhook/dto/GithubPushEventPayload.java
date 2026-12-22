package com.securedev.backend.githubwebhook.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * "push" event: only the fields SecureDev needs; everything else (commits, authors, ...) is skipped.
 *
 * @param before commit the ref pointed at before the push (all zeros when the ref was created)
 * @param after  commit it points at now (all zeros when the ref was deleted)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GithubPushEventPayload(
        String ref,
        String before,
        String after,
        GithubWebhookRepository repository,
        GithubWebhookInstallation installation
) {
}
