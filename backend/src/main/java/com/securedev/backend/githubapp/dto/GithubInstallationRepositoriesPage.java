package com.securedev.backend.githubapp.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** GET /installation/repositories (one page). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GithubInstallationRepositoriesPage(@JsonProperty("total_count") int totalCount,
                                                 List<Repository> repositories) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Repository(String name, Owner owner, @JsonProperty("default_branch") String defaultBranch,
                             @JsonProperty("private") boolean privateRepository) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Owner(String login) {
    }
}
