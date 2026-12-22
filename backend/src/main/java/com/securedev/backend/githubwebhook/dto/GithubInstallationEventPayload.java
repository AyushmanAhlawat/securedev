package com.securedev.backend.githubwebhook.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** "installation" event: action is e.g. "deleted", "suspend", "unsuspend". */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GithubInstallationEventPayload(
        String action,
        GithubWebhookInstallation installation
) {
}
