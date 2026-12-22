package com.securedev.backend.githubapp.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/** A 1-hour token for ONE repo. Never log it, store it in the DB, or write it to disk. */
public record GithubAppInstallationToken(
        String token,
        @JsonProperty("expires_at") Instant expiresAt
) {
    /** Hide the token if this record is ever printed. */
    @Override
    public String toString() {
        return "GithubAppInstallationToken[token=***, expiresAt=" + expiresAt + "]";
    }
}