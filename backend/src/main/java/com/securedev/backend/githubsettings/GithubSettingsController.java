package com.securedev.backend.githubsettings;

import com.securedev.backend.githubsettings.GithubSettingsResponses.GithubAccessCheckResponse;
import com.securedev.backend.githubsettings.GithubSettingsResponses.GithubSettingsResponse;
import com.securedev.backend.githubsettings.GithubSettingsResponses.SettingsRepositoryResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Settings → GitHub (reconnect: the Connect GitHub endpoints under /api/v1/onboarding/github). */
@RestController
public class GithubSettingsController {

    private final GithubSettingsService githubSettingsService;

    public GithubSettingsController(GithubSettingsService githubSettingsService) {
        this.githubSettingsService = githubSettingsService;
    }

    @GetMapping("/api/v1/settings/github")
    public GithubSettingsResponse getGithubSettings() {
        return githubSettingsService.getGithubSettings();
    }

    @GetMapping("/api/v1/settings/github/repositories")
    public List<SettingsRepositoryResponse> listRepositories() {
        return githubSettingsService.listRepositories();
    }

    @PostMapping("/api/v1/settings/github/check")
    public GithubAccessCheckResponse checkAgain() {
        return githubSettingsService.checkAgain();
    }
}
