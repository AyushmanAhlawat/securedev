package com.securedev.backend.preview.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * One open preview. {@code state}: OPEN (the dev server answers for the preview), NOT_LISTENING (nothing on that
 * port, or the workspace is stopped) or LOCALHOST_ONLY (it listens on 127.0.0.1 only; {@code hint} says what to do).
 *
 * @param previewOrigin the preview's origin (no ticket); works while the preview cookie is valid
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PreviewStatusResponse(String previewId, int port, String state, String hint, String previewOrigin,
                                    Instant openedAt, long requestCount, long bytesServed) {
}
