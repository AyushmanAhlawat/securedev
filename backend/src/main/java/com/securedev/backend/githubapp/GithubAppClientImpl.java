package com.securedev.backend.githubapp;

import com.securedev.backend.githubapp.dto.GithubAppInstallationResponse;
import com.securedev.backend.githubapp.dto.GithubAppInstallationToken;
import com.securedev.backend.githubapp.dto.GithubInstallationRepositoriesPage;
import com.securedev.backend.githubapp.dto.GithubAccessibleRepository;
import com.securedev.backend.githubapp.dto.GithubPullRequestResponse;
import com.securedev.backend.githubapp.dto.GithubRepositoryPermissionResponse;
import com.securedev.backend.githubapp.dto.GithubRepositoryResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class GithubAppClientImpl implements GithubAppClient {

    private static final int MAX_REPOSITORY_PAGES = 10;

    private static final String GITHUB_API_BASE_URL = "https://api.github.com";
    private static final String GITHUB_JSON_MEDIA_TYPE = "application/vnd.github+json";
    private static final String GITHUB_API_VERSION = "2022-11-28";
    /** Clone, fetch and push. */
    private static final Map<String, String> REPOSITORY_CONTENT_PERMISSIONS =
            Map.of("contents", "write", "metadata", "read");
    /** Only for opening PRs; kept separate so clone/push work even if this permission is missing. */
    private static final Map<String, String> PULL_REQUEST_PERMISSIONS =
            Map.of("pull_requests", "write", "metadata", "read");

    private final GithubAppJwtSigner githubAppJwtSigner;
    /** One shared, thread-safe client (not created per call). */
    private final RestClient githubAppRestClient;

    public GithubAppClientImpl(GithubAppJwtSigner githubAppJwtSigner) {
        this.githubAppJwtSigner = githubAppJwtSigner;
        this.githubAppRestClient = RestClient.builder()
                .baseUrl(GITHUB_API_BASE_URL)
                .defaultHeader(HttpHeaders.ACCEPT, GITHUB_JSON_MEDIA_TYPE)
                .defaultHeader("X-GitHub-Api-Version", GITHUB_API_VERSION)
                .build();
    }

    @Override
    public Optional<Long> findRepositoryInstallationId(String repositoryOwner, String repositoryName) {
        try {
            GithubAppInstallationResponse installationResponse = githubAppRestClient.get()
                    .uri("/repos/{owner}/{repo}/installation", repositoryOwner, repositoryName)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + githubAppJwtSigner.createGithubAppJwt())
                    .retrieve()
                    .body(GithubAppInstallationResponse.class);
            return Optional.ofNullable(installationResponse).map(GithubAppInstallationResponse::id);
        } catch (HttpClientErrorException.NotFound appNotInstalled) {
            return Optional.empty();
        }
    }

    @Override
    public GithubAppInstallationToken createRepositoryInstallationToken(Long installationId, String repositoryName) {
        return createScopedInstallationToken(installationId, repositoryName, REPOSITORY_CONTENT_PERMISSIONS);
    }

    @Override
    public GithubAppInstallationToken createPullRequestInstallationToken(Long installationId, String repositoryName) {
        return createScopedInstallationToken(installationId, repositoryName, PULL_REQUEST_PERMISSIONS);
    }

    @Override
    public GithubPullRequestResponse createPullRequest(String repositoryOwner, String repositoryName,
                                                       String headBranchName, String baseBranchName,
                                                       String pullRequestTitle, String pullRequestBody,
                                                       String pullRequestAccessToken) {
        Map<String, Object> pullRequestRequestBody = Map.of(
                "title", pullRequestTitle,
                "head", headBranchName,
                "base", baseBranchName,
                "body", pullRequestBody,
                "maintainer_can_modify", false);
        return githubAppRestClient.post()
                .uri("/repos/{owner}/{repo}/pulls", repositoryOwner, repositoryName)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + pullRequestAccessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(pullRequestRequestBody)
                .retrieve()
                .body(GithubPullRequestResponse.class);
    }

    @Override
    public List<GithubAccessibleRepository> listInstallationRepositories(Long installationId) {
        GithubAppInstallationToken metadataToken = githubAppRestClient.post()
                .uri("/app/installations/{installationId}/access_tokens", installationId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + githubAppJwtSigner.createGithubAppJwt())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("permissions", Map.of("metadata", "read")))
                .retrieve()
                .body(GithubAppInstallationToken.class);
        List<GithubAccessibleRepository> repositories = new java.util.ArrayList<>();
        for (int page = 1; page <= MAX_REPOSITORY_PAGES; page++) {
            GithubInstallationRepositoriesPage repositoriesPage = githubAppRestClient.get()
                    .uri("/installation/repositories?per_page=100&page={page}", page)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + metadataToken.token())
                    .retrieve()
                    .body(GithubInstallationRepositoriesPage.class);
            if (repositoriesPage == null || repositoriesPage.repositories() == null
                    || repositoriesPage.repositories().isEmpty()) {
                break;
            }
            repositoriesPage.repositories().forEach(repository -> repositories.add(new GithubAccessibleRepository(
                    repository.owner().login(), repository.name(), repository.defaultBranch(),
                    repository.privateRepository())));
            if (repositories.size() >= repositoriesPage.totalCount()) {
                break;
            }
        }
        return repositories;
    }

    /** Limit the token to ONE repo and only the permissions this use needs. */
    private GithubAppInstallationToken createScopedInstallationToken(Long installationId, String repositoryName,
                                                                     Map<String, String> tokenPermissions) {
        Map<String, Object> tokenRequestBody = Map.of(
                "repositories", List.of(repositoryName),
                "permissions", tokenPermissions);
        return githubAppRestClient.post()
                .uri("/app/installations/{installationId}/access_tokens", installationId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + githubAppJwtSigner.createGithubAppJwt())
                .contentType(MediaType.APPLICATION_JSON)
                .body(tokenRequestBody)
                .retrieve()
                .body(GithubAppInstallationToken.class);
    }

    @Override
    public String getUserRepositoryPermission(String repositoryOwner, String repositoryName,
                                              String githubLogin, String installationAccessToken) {
        try {
            GithubRepositoryPermissionResponse permissionResponse = githubAppRestClient.get()
                    .uri("/repos/{owner}/{repo}/collaborators/{login}/permission",
                            repositoryOwner, repositoryName, githubLogin)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + installationAccessToken)
                    .retrieve()
                    .body(GithubRepositoryPermissionResponse.class);
            return permissionResponse == null ? "none" : permissionResponse.permission();
        } catch (HttpClientErrorException.NotFound userNotCollaborator) {
            return "none";
        }
    }

    @Override
    public String getRepositoryDefaultBranch(String repositoryOwner, String repositoryName,
                                             String installationAccessToken) {
        GithubRepositoryResponse repositoryResponse = githubAppRestClient.get()
                .uri("/repos/{owner}/{repo}", repositoryOwner, repositoryName)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + installationAccessToken)
                .retrieve()
                .body(GithubRepositoryResponse.class);
        return repositoryResponse == null ? null : repositoryResponse.defaultBranch();
    }
}
