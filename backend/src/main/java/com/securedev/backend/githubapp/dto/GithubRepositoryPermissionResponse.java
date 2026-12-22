package com.securedev.backend.githubapp.dto;

/** "admin", "write", "read" or "none". */
public record GithubRepositoryPermissionResponse(String permission) {
}