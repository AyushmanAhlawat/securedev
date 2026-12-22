package com.securedev.backend.githubwebhook.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A repository inside a webhook payload: "owner/name", and (push events) GitHub's current default branch.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GithubWebhookRepository(
        @JsonProperty("full_name") String fullName,
        @JsonProperty("default_branch") String defaultBranch
) {
}
