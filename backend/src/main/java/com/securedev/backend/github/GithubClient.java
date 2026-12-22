package com.securedev.backend.github;

import com.securedev.backend.github.dto.GithubUserProfile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class GithubClient {
    // Establish response connection
    private final RestClient restClient;
    public GithubClient(RestClient.Builder restClientBuilder){
        this.restClient = restClientBuilder.build();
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
