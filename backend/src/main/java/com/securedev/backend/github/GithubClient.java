package com.securedev.backend.github;

import com.securedev.backend.github.dto.GithubUserProfile;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;

@Component
public class GithubClient {
    // Establish response connection
    private final RestClient restClient;
    public GithubClient(RestClient.Builder restClientBuilder){
        this.restClient = restClientBuilder.build();
    }

    /** Feature O4: the SecureDev App installations this token's user can access (at most 1,000). */
    public List<GithubUserInstallation> listUserInstallations(String accessToken) {
        List<GithubUserInstallation> userInstallations = new ArrayList<>();
        for (int page = 1; page <= 10; page++) {
            UserInstallationsPage installationsPage = restClient.get()
                    .uri("https://api.github.com/user/installations?per_page=100&page={page}", page)
                    .header("Authorization", "Bearer " + accessToken)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .retrieve()
                    .body(UserInstallationsPage.class);
            if (installationsPage == null || installationsPage.installations() == null) {
                break;
            }
            for (UserInstallationsPage.Installation installation : installationsPage.installations()) {
                if (installation.id() != null && installation.account() != null) {
                    userInstallations.add(new GithubUserInstallation(installation.id(), installation.account().id(),
                            installation.account().login(), installation.account().type(),
                            installation.repositorySelection()));
                }
            }
            if (installationsPage.installations().size() < 100) {
                break;
            }
        }
        return userInstallations;
    }

    /** Feature O4 (O4-G1): is the token's user an active owner of this organization? Needs "Members: read". */
    public GithubOrgMembership getOrgMembership(String accessToken, String organizationLogin) {
        try {
            OrgMembership membership = restClient.get()
                    .uri("https://api.github.com/user/memberships/orgs/{org}", organizationLogin)
                    .header("Authorization", "Bearer " + accessToken)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .retrieve()
                    .body(OrgMembership.class);
            return membership != null && "admin".equals(membership.role()) && "active".equals(membership.state())
                    ? GithubOrgMembership.OWNER : GithubOrgMembership.NOT_OWNER;
        } catch (HttpClientErrorException.NotFound notInTheOrganization) {
            return GithubOrgMembership.NOT_OWNER;
        } catch (HttpClientErrorException.Forbidden permissionMissing) {
            return GithubOrgMembership.PERMISSION_NOT_ACCEPTED;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record UserInstallationsPage(List<Installation> installations) {
        @JsonIgnoreProperties(ignoreUnknown = true)
        record Installation(Long id, Account account,
                            @JsonProperty("repository_selection") String repositorySelection) {
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        record Account(Long id, String login, String type) {
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record OrgMembership(String role, String state) {
    }

    /** Who owns this token? Used once at sign-in to identify the user. */
    public GithubUserProfile getAuthenticatedUserProfile(String accessToken) {
        return restClient.get()
                .uri("https://api.github.com/user")
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .retrieve()
                .body(GithubUserProfile.class);
    }


}
