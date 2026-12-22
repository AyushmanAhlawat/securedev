package com.securedev.backend.githubapp.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** GET /repos/{owner}/{repo}: only the default branch is read. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GithubRepositoryResponse(@JsonProperty("default_branch") String defaultBranch) {
}
