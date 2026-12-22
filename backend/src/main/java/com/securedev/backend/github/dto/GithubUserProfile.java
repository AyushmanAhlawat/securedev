package com.securedev.backend.github.dto;

/**
 * The fields SecureDev needs from GitHub's GET /user response.
 * Unknown JSON fields are ignored.
 *
 * @param id    GitHub's permanent numeric user id
 * @param login GitHub username
 * @param name  profile display name (may be null)
 */
public record GithubUserProfile(
        Long id,
        String login,
        String name
) {
}