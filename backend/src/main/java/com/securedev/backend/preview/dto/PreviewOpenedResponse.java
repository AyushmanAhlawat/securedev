package com.securedev.backend.preview.dto;

/**
 * The URL to open ONCE in the member's browser: it carries a single-use ticket ({@code ticketExpiresInSeconds}),
 * which the preview origin exchanges for its own cookie. Never cached, never logged.
 */
public record PreviewOpenedResponse(String previewId, int port, String previewUrl, long ticketExpiresInSeconds) {

    @Override
    public String toString() {
        return "PreviewOpenedResponse[" + previewId + ", port " + port + "]";
    }
}
