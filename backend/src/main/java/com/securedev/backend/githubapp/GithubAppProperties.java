package com.securedev.backend.githubapp;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * GitHub App settings, read from env vars through application.properties.
 * The private key stays a file PATH: we never put key contents in config.
 */
@ConfigurationProperties(prefix = "github.app")
public record GithubAppProperties(
        Long appId,
        String privateKeyPath
) {
}