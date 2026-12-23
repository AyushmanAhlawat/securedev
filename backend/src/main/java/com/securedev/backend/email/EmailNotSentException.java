package com.securedev.backend.email;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** The mail server refused or was unreachable: a fixed 503 for the caller. */
public class EmailNotSentException extends ResponseStatusException {

    public EmailNotSentException() {
        super(HttpStatus.SERVICE_UNAVAILABLE, "The email could not be sent right now. Please try again shortly.");
    }
}
