package com.securedev.backend.githubapp;

/** Creates the short-lived JWT that proves "I am the SecureDev GitHub App". */
public interface GithubAppJwtSigner {

    /** A fresh JWT valid for about 9 minutes. Never log or store it. */
    String createGithubAppJwt();
}