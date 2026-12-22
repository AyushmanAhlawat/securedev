package com.securedev.backend.file;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Headers for every response that carries workspace file names or contents. */
final class WorkspaceFileResponseHeaders {

    private static final String X_CONTENT_TYPE_OPTIONS_HEADER = "X-Content-Type-Options";

    private WorkspaceFileResponseHeaders() {
    }

    /** 200 that browsers and proxies must not store, and whose type is never sniffed. */
    static <T> ResponseEntity<T> okWithoutCaching(T responseBody) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(X_CONTENT_TYPE_OPTIONS_HEADER, "nosniff")
                .body(responseBody);
    }

    /** Same, with a strong ETag (the file's version). */
    static <T> ResponseEntity<T> okWithoutCaching(T responseBody, String entityTag) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(X_CONTENT_TYPE_OPTIONS_HEADER, "nosniff")
                .eTag(entityTag)
                .body(responseBody);
    }

    /** 201 for a new file or folder: never stored, never sniffed; a new file carries its version as a strong ETag. */
    static <T> ResponseEntity<T> createdWithoutCaching(T responseBody, String entityTagOrNull) {
        ResponseEntity.BodyBuilder created = ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .header(X_CONTENT_TYPE_OPTIONS_HEADER, "nosniff");
        if (entityTagOrNull != null) {
            created.eTag(entityTagOrNull);
        }
        return created.body(responseBody);
    }
}
