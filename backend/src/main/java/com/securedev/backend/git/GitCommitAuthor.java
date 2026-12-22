package com.securedev.backend.git;

/** Author written into a commit, e.g. ("octocat", "583231+octocat@users.noreply.github.com"). */
public record GitCommitAuthor(
        String authorName,
        String authorEmail
) {

    /** GitHub's private noreply address links the commit to the user's account. */
    public static GitCommitAuthor ofGithubUser(String githubLogin, Long githubUserId) {
        return new GitCommitAuthor(githubLogin, githubUserId + "+" + githubLogin + "@users.noreply.github.com");
    }
}
