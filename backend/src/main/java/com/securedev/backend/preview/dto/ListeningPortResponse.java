package com.securedev.backend.preview.dto;

/** A port something listens on in the workspace (1024+, not a project service). */
public record ListeningPortResponse(int port, boolean localhostOnly) {
}
