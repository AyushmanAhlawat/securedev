package com.securedev.backend.onboarding;

import com.securedev.backend.onboarding.OnboardingResponses.ChooseRepositoriesRequest;
import com.securedev.backend.onboarding.OnboardingResponses.CreatedProjectResponse;
import com.securedev.backend.onboarding.OnboardingResponses.ConnectStartResponse;
import com.securedev.backend.onboarding.OnboardingResponses.ConnectStatusResponse;
import jakarta.servlet.http.HttpServletRequest;
import com.securedev.backend.onboarding.OnboardingResponses.InstallationRepositoryResponse;
import com.securedev.backend.onboarding.OnboardingResponses.MeResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Feature O4: who am I + the onboarding steps (connect GitHub, choose repositories, invite later). */
@RestController
public class OnboardingController {

    private final OnboardingService onboardingService;
    private final GithubConnectService githubConnectService;

    public OnboardingController(OnboardingService onboardingService, GithubConnectService githubConnectService) {
        this.onboardingService = onboardingService;
        this.githubConnectService = githubConnectService;
    }

    @GetMapping("/api/v1/me")
    public MeResponse me() {
        return onboardingService.me();
    }

    @PostMapping("/api/v1/onboarding/github/connect")
    public ConnectStartResponse startConnect(HttpServletRequest request) {
        return new ConnectStartResponse(githubConnectService.start(request));
    }

    @GetMapping("/api/v1/onboarding/github/connect")
    public ConnectStatusResponse connectStatus(HttpServletRequest request) {
        return githubConnectService.status(request);
    }

    @PostMapping("/api/v1/onboarding/github/connect/installations/{installationId}")
    public ResponseEntity<Void> chooseInstallation(@PathVariable Long installationId, HttpServletRequest request) {
        githubConnectService.choose(installationId, request);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/api/v1/onboarding/github/connect")
    public ResponseEntity<Void> cancelConnect(HttpServletRequest request) {
        githubConnectService.cancel(request);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/v1/onboarding/repositories")
    public List<InstallationRepositoryResponse> repositories() {
        return onboardingService.listRepositories();
    }

    @PostMapping("/api/v1/onboarding/repositories")
    public ResponseEntity<List<CreatedProjectResponse>> chooseRepositories(@RequestBody ChooseRepositoriesRequest body) {
        return ResponseEntity.status(201).body(onboardingService.chooseRepositories(body.repositories()));
    }

    @PostMapping("/api/v1/onboarding/invite/skip")
    public ResponseEntity<Void> skipInvite() {
        onboardingService.skipTeamInvite();
        return ResponseEntity.noContent().build();
    }
}
