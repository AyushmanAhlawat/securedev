package com.securedev.backend.githubapp;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * GitHub App settings, read from env vars through application.properties.
 * The private key stays a file PATH: we never put key contents in config.
 */
@ConfigurationProperties(prefix = "github.app")
public record GithubAppProperties(
        Long appId,
        String privateKeyPath,
        /** Feature O4: the App's URL name (https://github.com/apps/<slug>), env GITHUB_APP_SLUG. */
        String slug,
        /**
         * Feature O4: the GitHub App's OWN OAuth client (env GITHUB_APP_CLIENT_ID / GITHUB_APP_CLIENT_SECRET), used to
         * prove who installed it. Not GITHUB_CLIENT_ID, which is the separate OAuth App of the legacy sign-in.
         */
        String clientId,
        String clientSecret
) {

    /** A GitHub App's client id starts with "Iv"; an OAuth App's does not. Checked at start-up (values never shown). */
    public GithubAppProperties {
        if (clientId == null || !clientId.startsWith("Iv")) {
            throw new IllegalStateException("GITHUB_APP_CLIENT_ID is missing or is not a GitHub App client id: set it to "
                    + "the client id on the GitHub App's settings page (it starts with \"Iv\"), not the legacy "
                    + "OAuth App's GITHUB_CLIENT_ID.");
        }
        if (clientSecret == null || clientSecret.isBlank()) {
            throw new IllegalStateException("GITHUB_APP_CLIENT_SECRET is missing: generate a client secret on the "
                    + "GitHub App's settings page and set it.");
        }
    }

    /** Hide the client secret if this record is ever printed. */
    @Override
    public String toString() {
        return "GithubAppProperties[appId=" + appId + ", slug=" + slug + ", clientSecret=***]";
    }
}