package com.securedev.backend.githubwebhook.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** "installation_repositories" event: action "removed" lists repos taken away from the App. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GithubInstallationRepositoriesEventPayload(
        String action,
        GithubWebhookInstallation installation,
        @JsonProperty("repositories_removed") List<GithubWebhookRepository> repositoriesRemoved
) {
}
