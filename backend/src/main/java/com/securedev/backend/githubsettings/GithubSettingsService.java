package com.securedev.backend.githubsettings;

import com.securedev.backend.githubsettings.GithubSettingsResponses.GithubAccessCheckResponse;
import com.securedev.backend.githubsettings.GithubSettingsResponses.GithubSettingsResponse;
import com.securedev.backend.githubsettings.GithubSettingsResponses.SettingsRepositoryResponse;

import java.util.List;

/**
 * Settings → GitHub (github.manage): connection status, installations, repositories, and Check again, which asks
 * GitHub and disables or re-enables projects whose repository the App lost or got back (as the webhooks would).
 */
public interface GithubSettingsService {

    GithubSettingsResponse getGithubSettings();

    List<SettingsRepositoryResponse> listRepositories();

    GithubAccessCheckResponse checkAgain();
}
