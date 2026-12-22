package com.securedev.backend.config;

/**
 * JSON body of every API error. {@code message} is always a fixed, safe text:
 * never an exception message from a library, a stack trace, a server path or a rejected value.
 *
 * @param path the request path (URL path only, no query string)
 */
public record ApiErrorResponse(
        int status,
        String error,
        String message,
        String path
) {
}
