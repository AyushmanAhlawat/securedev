package com.securedev.backend.githubapp.dto;

/** GitHub's answer to "is the app installed on this repo?" (we only need the id). */
public record GithubAppInstallationResponse(Long id) {
}