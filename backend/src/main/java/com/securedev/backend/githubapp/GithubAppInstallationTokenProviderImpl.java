package com.securedev.backend.githubapp;

import com.securedev.backend.githubapp.dto.GithubAppInstallationToken;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class GithubAppInstallationTokenProviderImpl implements GithubAppInstallationTokenProvider {

    /** Get a new token when the cached one has less than this left. */
    private static final Duration TOKEN_REFRESH_MARGIN = Duration.ofMinutes(5);

    private final GithubAppClient githubAppClient;

    /** Key "installationId:repositoryName" (or "pull-request:..." for PR-only tokens) -> token. In memory only. */
    private final Map<String, GithubAppInstallationToken> cachedRepositoryTokens = new ConcurrentHashMap<>();

    public GithubAppInstallationTokenProviderImpl(GithubAppClient githubAppClient) {
        this.githubAppClient = githubAppClient;
    }

    @Override
    public String getRepositoryAccessToken(Long installationId, String repositoryName) {
        String cacheKey = installationId + ":" + repositoryName;
        GithubAppInstallationToken repositoryToken = cachedRepositoryTokens.compute(cacheKey,
                (key, cachedToken) -> isStillFresh(cachedToken)
                        ? cachedToken
                        : githubAppClient.createRepositoryInstallationToken(installationId, repositoryName));
        return repositoryToken.token();
    }

    @Override
    public String getPullRequestAccessToken(Long installationId, String repositoryName) {
        // Own key prefix: a PR-only token is never handed out for clone/push, and vice versa.
        String cacheKey = "pull-request:" + installationId + ":" + repositoryName;
        GithubAppInstallationToken pullRequestToken = cachedRepositoryTokens.compute(cacheKey,
                (key, cachedToken) -> isStillFresh(cachedToken)
                        ? cachedToken
                        : githubAppClient.createPullRequestInstallationToken(installationId, repositoryName));
        return pullRequestToken.token();
    }

    private static boolean isStillFresh(GithubAppInstallationToken cachedToken) {
        return cachedToken != null
                && cachedToken.expiresAt() != null
                && Instant.now().plus(TOKEN_REFRESH_MARGIN).isBefore(cachedToken.expiresAt());
    }
}