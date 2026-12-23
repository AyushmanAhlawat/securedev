package com.securedev.backend.githubwebhook.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** "installation_repositories" event: "removed" lists repos taken away from the App, "added" repos given back. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GithubInstallationRepositoriesEventPayload(
        String action,
        GithubWebhookInstallation installation,
        @JsonProperty("repositories_removed") List<GithubWebhookRepository> repositoriesRemoved,
        @JsonProperty("repositories_added") List<GithubWebhookRepository> repositoriesAdded
) {
}
