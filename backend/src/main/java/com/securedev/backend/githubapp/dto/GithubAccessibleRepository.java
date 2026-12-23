package com.securedev.backend.githubapp.dto;

/** One repository the App may access in an installation (names and default branch only). */
public record GithubAccessibleRepository(String owner, String name, String defaultBranch, boolean privateRepository) {
}
