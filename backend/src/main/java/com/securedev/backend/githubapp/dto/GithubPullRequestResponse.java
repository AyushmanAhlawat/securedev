package com.securedev.backend.githubapp.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** The fields SecureDev needs from GitHub's "create a pull request" response. */
public record GithubPullRequestResponse(
        Integer number,
        @JsonProperty("html_url") String htmlUrl
) {
}
