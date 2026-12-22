package com.securedev.backend.preview;

/** Outcome of checking a preview-origin request's cookie. {@code openPreview} is set only when ALLOWED. */
public record PreviewAuthorization(Outcome outcome, OpenPreview openPreview) {

    public enum Outcome { ALLOWED, NOT_FOUND, TURNED_OFF }

    static PreviewAuthorization notFound() { return new PreviewAuthorization(Outcome.NOT_FOUND, null); }
    static PreviewAuthorization turnedOff() { return new PreviewAuthorization(Outcome.TURNED_OFF, null); }
    static PreviewAuthorization allowed(OpenPreview openPreview) { return new PreviewAuthorization(Outcome.ALLOWED, openPreview); }
}
