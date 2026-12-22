package com.securedev.backend.githubwebhook.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** The "installation" object of a webhook payload: only the id is read. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GithubWebhookInstallation(
        Long id
) {
}
