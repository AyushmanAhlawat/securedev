package com.securedev.backend.github;

/**
 * Feature O4: a GitHub App user access token. Kept only in server memory, never stored, logged or sent to a browser;
 * hidden if this record is ever printed.
 */
public record GithubUserAccessToken(String value) {

    @Override
    public String toString() {
        return "GithubUserAccessToken[***]";
    }
}
