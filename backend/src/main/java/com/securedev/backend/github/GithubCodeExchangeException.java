package com.securedev.backend.github;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** GitHub refused a code exchange; only GitHub's error category is kept (e.g. redirect_uri_mismatch, HTTP 401). */
public class GithubCodeExchangeException extends ResponseStatusException {

    private final String category;

    public GithubCodeExchangeException(String category) {
        super(HttpStatus.BAD_GATEWAY, "GitHub sign-in failed");
        this.category = category;
    }

    public String category() {
        return category;
    }
}
